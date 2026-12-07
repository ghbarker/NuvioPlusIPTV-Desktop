//go:build windows && nuvio_windows_vpn

package main

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"golang.zx2c4.com/wireguard/tun"
	"nuvio-vpn-http/internal/netstack"
)

type fakeOpenVPN struct {
	cb                                                        openVPNCallbacks
	outgoing                                                  chan []byte
	peer                                                      tun.Device
	allowUp, allowDown, configured, connected, stopped, freed chan struct{}
	stopOnce                                                  sync.Once
	sent, received                                            atomic.Int32
}

func (f *fakeOpenVPN) create(_ openVPNOptions, callbacks openVPNCallbacks) uintptr {
	f.cb = callbacks
	return 1
}
func (f *fakeOpenVPN) run(_ uintptr) {
	bridge := openVPNSession(f.cb.owner)
	if !bridge.configure([]string{"10.252.18.2/24"}, []string{"10.252.18.1"}, 1280) {
		return
	}
	close(f.configured)
	select {
	case <-f.allowUp:
	case <-f.stopped:
		return
	}
	bridge.event(openVPNConnected, 1)
	close(f.connected)
	peerReadDone := make(chan struct{})
	go func() {
		defer close(peerReadDone)
		buffers, sizes := [][]byte{make([]byte, 1500)}, make([]int, 1)
		for {
			count, err := f.peer.Read(buffers, sizes, 0)
			if err != nil || count == 0 {
				return
			}
			f.received.Add(1)
			bridge.receive(buffers[0][:sizes[0]])
		}
	}()
	defer func() {
		f.peer.Close()
		<-peerReadDone
	}()
	for {
		select {
		case <-f.stopped:
			return
		case <-f.allowDown:
			f.allowDown = nil
			bridge.event(openVPNDown, 0)
		case packet := <-f.outgoing:
			_, _ = f.peer.Write([][]byte{packet}, 0)
		}
	}
}
func (f *fakeOpenVPN) send(_ uintptr, packet []byte) bool {
	select {
	case f.outgoing <- append([]byte(nil), packet...):
		f.sent.Add(1)
		return true
	default:
		return false
	}
}
func (f *fakeOpenVPN) stop(_ uintptr) { f.stopOnce.Do(func() { close(f.stopped) }) }
func (f *fakeOpenVPN) free(_ uintptr) { close(f.freed) }

func TestWindowsOpenVPNPacketBridge(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	peer, network, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.252.18.1")}, nil, 1280)
	if err != nil {
		t.Fatal(err)
	}
	listener, err := network.ListenTCPAddrPort(netip.MustParseAddrPort("10.252.18.1:9090"))
	if err != nil {
		t.Fatal(err)
	}
	reached := make(chan struct{})
	server := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/hold" {
			_, _ = io.WriteString(w, "received ")
			w.(http.Flusher).Flush()
			close(reached)
			<-r.Context().Done()
			return
		}
		_, _ = io.WriteString(w, "through fake OpenVPN packet peer")
	})}
	defer server.Close()
	go server.Serve(listener)
	fake := &fakeOpenVPN{
		outgoing: make(chan []byte, 64), peer: peer, allowUp: make(chan struct{}), allowDown: make(chan struct{}),
		configured: make(chan struct{}), connected: make(chan struct{}), stopped: make(chan struct{}), freed: make(chan struct{}),
	}
	fixture, err := json.Marshal(tunnelInput{Addresses: []string{"10.252.19.2"}, DNS: []string{"10.252.19.1"},
		MTU: 1280, Token: testToken, TunnelHTTPS: true})
	if err != nil {
		t.Fatal(err)
	}
	proxy, err := newHTTPTunnel(string(fixture))
	if err != nil {
		t.Fatal(err)
	}
	defer proxy.close()
	bridge, err := attachOpenVPNWindows(proxy, fake, openVPNOptions{})
	if err != nil {
		t.Fatal(err)
	}
	wait := func(ready <-chan struct{}) {
		t.Helper()
		select {
		case <-ready:
		case <-ctx.Done():
			t.Fatal("OpenVPN packet fixture timed out")
		}
	}
	proxyURL, _ := url.Parse("http://" + proxy.listener.Addr().String())
	client := proxyClient(t, proxyURL, true)
	const target = "http://10.252.18.1:9090"
	do := func(path string) *http.Response {
		t.Helper()
		response, err := client.Get(target + path)
		if err != nil {
			t.Fatal(err)
		}
		return response
	}
	wait(fake.configured)
	bypass := do("/clip")
	bypass.Body.Close()
	if bypass.StatusCode != http.StatusServiceUnavailable {
		t.Fatal("unconnected engine admitted a request")
	}
	close(fake.allowUp)
	wait(fake.connected)
	if <-bridge.firstResult != "ready" {
		t.Fatal("the authenticated generation did not signal readiness")
	}
	response := do("/clip")
	body, err := io.ReadAll(response.Body)
	response.Body.Close()
	if err != nil || response.StatusCode != http.StatusOK || !strings.Contains(string(body), "fake OpenVPN packet peer") ||
		fake.sent.Load() == 0 || fake.received.Load() == 0 {
		t.Fatal("HTTP did not traverse the two private IP stacks")
	}
	inflight := do("/hold")
	wait(reached)
	prefix := make([]byte, len("received "))
	if _, err := io.ReadFull(inflight.Body, prefix); err != nil {
		t.Fatal(err)
	}
	close(fake.allowDown)
	ended := make(chan error, 1)
	go func() { _, err := inflight.Body.Read(make([]byte, 1)); ended <- err }()
	select {
	case err := <-ended:
		if err == nil {
			t.Fatal("transport continued after DOWN")
		}
	case <-time.After(time.Second):
		t.Fatal("active HTTP socket survived OpenVPN DOWN")
	}
	inflight.Body.Close()
	unready := do("/clip")
	unready.Body.Close()
	if unready.StatusCode != http.StatusServiceUnavailable {
		t.Fatal("retired engine admitted a request")
	}
	proxy.close()
	wait(fake.freed)
	if openVPNSession(bridge.owner) != nil {
		t.Fatal("callback owner survived native free")
	}
	t.Log("HTTP packet round trip, pre-connect block, DOWN cancellation, and stop/free passed")
}
func TestWindowsOpenVPNStartupReportsAuthenticationRejection(t *testing.T) {
	session := &openVPNPacketBridge{firstResult: make(chan string, 1)}
	session.event(openVPNAuthRejected, 0)
	session.event(openVPNFailed, 0)
	if <-session.firstResult != "authentication_rejected" {
		t.Fatal("authentication rejection was replaced by a later transport failure")
	}
}
