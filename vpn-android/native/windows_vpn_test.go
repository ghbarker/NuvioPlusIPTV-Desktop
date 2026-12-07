//go:build windows && nuvio_windows_vpn

package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"golang.org/x/crypto/curve25519"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"nuvio-vpn-http/internal/netstack"
)

func TestWindowsWireGuardValidation(t *testing.T) {
	key := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{29}, 32))
	valid := "[Interface]\nPrivateKey=" + key + "\nAddress=10.233.11.2/32\nDNS=10.233.11.1\n" +
		"[Peer]\nPublicKey=" + key + "\nEndpoint=peer.invalid:51820\nAllowedIPs=0.0.0.0/0\n"
	for _, tc := range []struct {
		name, config string
	}{
		{"partial route", strings.Replace(valid, "0.0.0.0/0", "10.0.0.0/8", 1)},
		{"unrouted IPv6", strings.Replace(valid, "10.233.11.2/32", "10.233.11.2/32,fd00::2/128", 1)},
		{"local DNS", strings.Replace(valid, "10.233.11.1", "127.0.0.1", 1)},
		{"DNS search domain", strings.Replace(valid, "10.233.11.1", "10.233.11.1,private.test", 1)},
		{"invalid DNS label", strings.Replace(valid, "peer.invalid", "peer_.invalid", 1)},
		{"executable profile directive", strings.Replace(valid, "[Peer]", "PostUp=exit\n[Peer]", 1)},
		{"multiple peers", valid + "[Peer]\nPublicKey=" + key},
	} {
		t.Run(tc.name, func(t *testing.T) {
			if _, err := parseWindowsWireGuardProfile(tc.config); err == nil {
				t.Fatal("invalid profile accepted")
			}
		})
	}
	result, err := parseWindowsWireGuardProfile("\uFEFF" + strings.ReplaceAll(valid, "\n", "\r\n"))
	if err != nil || result.remoteHost != "peer.invalid" || result.input.MTU != 1280 {
		t.Fatal("normal Windows profile refused")
	}
	for _, address := range []string{"http://localhost.", "http://127.1", "https://[::ffff:127.0.0.1]:20", "http://0.0.0.0", "http://foo@bar", "http://example.com:0", "ftp://example.com"} {
		if windowsProxyPreparation(context.Background(), address) != blockPlayback {
			t.Fatalf("proxy accepted unsafe destination %q", address)
		}
	}
}

func TestWindowsProxyReselectsEachRedirectScope(t *testing.T) {
	didHTTPS := atomic.Int32{}
	didHTTP := atomic.Int32{}
	reachedDirect := atomic.Int32{}
	directDown := atomic.Bool{}
	privateDown := atomic.Bool{}
	httpSite := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		didHTTP.Add(1)
		if r.URL.Path == "/go-https" {
			http.Redirect(w, r, "https://secure.test/go-http", http.StatusFound)
			return
		}
		_, _ = io.WriteString(w, "through private HTTP")
	}))
	defer httpSite.Close()
	httpsSite := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/go-http" {
			http.Redirect(w, r, "http://plain.test/media", http.StatusFound)
			return
		}
		_, _ = io.WriteString(w, "through TLS")
	}))
	defer httpsSite.Close()
	for _, both := range []bool{false, true} {
		name := "HTTP-only"
		if both {
			name = "HTTP and HTTPS"
		}
		t.Run(name, func(t *testing.T) {
			tunnel, proxy := testProxy(t, func(ctx context.Context, network, target string) (net.Conn, error) {
				if privateDown.Load() {
					return nil, errors.New("test tunnel offline")
				}
				if strings.HasPrefix(target, "plain.test:") {
					return (&net.Dialer{}).DialContext(ctx, network, httpSite.Listener.Addr().String())
				}
				didHTTPS.Add(1)
				return (&net.Dialer{}).DialContext(ctx, network, httpsSite.Listener.Addr().String())
			})
			tunnel.mu.Lock()
			tunnel.tunnelHTTPS = both
			tunnel.direct = &http.Transport{DialContext: func(ctx context.Context, network, _ string) (net.Conn, error) {
				reachedDirect.Add(1)
				if directDown.Load() {
					return nil, errors.New("direct should not be tried")
				}
				return (&net.Dialer{}).DialContext(ctx, network, httpsSite.Listener.Addr().String())
			}}
			tunnel.mu.Unlock()
			didHTTP.Store(0)
			didHTTPS.Store(0)
			reachedDirect.Store(0)
			client := proxyClient(t, proxy, true)
			client.CheckRedirect = nil
			tlsConfig := httpsSite.Client().Transport.(*http.Transport).TLSClientConfig.Clone()
			tlsConfig.ServerName = "example.com"
			client.Transport.(*http.Transport).TLSClientConfig = tlsConfig
			result, err := client.Get("http://plain.test/go-https")
			if err != nil {
				t.Fatal(err)
			}
			body, _ := io.ReadAll(result.Body)
			result.Body.Close()
			if result.StatusCode != http.StatusOK || string(body) != "through private HTTP" || didHTTP.Load() != 2 {
				t.Fatal("HTTP redirect destination escaped private transport")
			}
			if (both && (didHTTPS.Load() != 1 || reachedDirect.Load() != 0)) ||
				(!both && (didHTTPS.Load() != 0 || reachedDirect.Load() != 1)) {
				t.Fatal("HTTPS redirect destination did not follow scope")
			}
			if both {
				client.Transport.(*http.Transport).CloseIdleConnections()
				tunnel.transport.CloseIdleConnections()
				privateDown.Store(true)
				directDown.Store(true)
				result, err := client.Get("http://plain.test/media")
				if err != nil || result.StatusCode != http.StatusBadGateway {
					t.Fatal("failed HTTP tunnel was not blocked")
				}
				result.Body.Close()
				if result, err := client.Get("https://secure.test/media"); err == nil {
					result.Body.Close()
					t.Fatal("failed HTTPS tunnel was not blocked")
				}
				if reachedDirect.Load() != 0 {
					t.Fatal("failed protected transport attempted a direct dial")
				}
			}
		})
	}
}

func TestWindowsWireGuardExecutable(t *testing.T) {
	executable := os.Getenv("NUVIO_WINDOWS_WIREGUARD_HELPER")
	if executable == "" {
		t.Skip("set NUVIO_WINDOWS_WIREGUARD_HELPER to exercise the packaged executable")
	}
	ctx, lifetime := context.WithTimeout(context.Background(), 35*time.Second)
	defer lifetime()
	serverKey, clientKey := make([]byte, 32), make([]byte, 32)
	if _, err := rand.Read(serverKey); err != nil {
		t.Fatal(err)
	}
	if _, err := rand.Read(clientKey); err != nil {
		t.Fatal(err)
	}
	serverPublic, err := curve25519.X25519(serverKey, curve25519.Basepoint)
	if err != nil {
		t.Fatal(err)
	}
	clientPublic, err := curve25519.X25519(clientKey, curve25519.Basepoint)
	if err != nil {
		t.Fatal(err)
	}
	tun, network, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr("10.253.18.1")}, nil, 1280)
	if err != nil {
		t.Fatal(err)
	}
	quiet := func(string, ...any) {}
	peer := device.NewDevice(tun, conn.NewDefaultBind(), &device.Logger{Verbosef: quiet, Errorf: quiet})
	defer peer.Close()
	serverConfig := "private_key=" + hex.EncodeToString(serverKey) + "\nlisten_port=0\npublic_key=" +
		hex.EncodeToString(clientPublic) + "\nallowed_ip=10.253.18.2/32\n"
	if peer.IpcSet(serverConfig) != nil || peer.Up() != nil {
		t.Fatal("test peer did not start")
	}
	state, err := peer.IpcGet()
	if err != nil {
		t.Fatal(err)
	}
	udpPort := ""
	for line := range strings.SplitSeq(state, "\n") {
		if value, found := strings.CutPrefix(line, "listen_port="); found {
			udpPort = value
			break
		}
	}
	if udpPort == "" || udpPort == "0" {
		t.Fatal("test peer has no UDP port")
	}
	listener, err := network.ListenTCPAddrPort(netip.MustParseAddrPort("10.253.18.1:8080"))
	if err != nil {
		t.Fatal(err)
	}
	media := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		http.ServeContent(w, r, "media.ts", time.Time{}, bytes.NewReader([]byte("fixture-video")))
	})}
	defer media.Close()
	go func() { _ = media.Serve(listener) }()

	profile := "[Interface]\nPrivateKey=" + base64.StdEncoding.EncodeToString(clientKey) +
		"\nAddress=10.253.18.2/32\nDNS=10.253.18.1\n[Peer]\nPublicKey=" + base64.StdEncoding.EncodeToString(serverPublic) +
		"\nAllowedIPs=0.0.0.0/0\nEndpoint=127.0.0.1:" + udpPort + "\n"
	const mediaURL = "http://10.253.18.1:8080/clip"
	runOptionalAdapterFixture(t, ctx, executable, profile, mediaURL)
	validation, _ := json.Marshal(windowsTunnelRequest{Config: profile, Validate: true})
	parse := exec.CommandContext(ctx, executable)
	parse.Stdin = bytes.NewReader(append(validation, '\n'))
	got, err := parse.Output()
	if err != nil || string(bytes.TrimSpace(got)) != `{"status":"valid"}` {
		t.Fatal("packaged helper validation failed")
	}
	child := exec.CommandContext(ctx, executable)
	stdin, err := child.StdinPipe()
	if err != nil {
		t.Fatal(err)
	}
	stdout, err := child.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	if err = child.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() {
		stdin.Close()
		if child.ProcessState == nil {
			child.Process.Kill()
			_ = child.Wait()
		}
	}()
	request := windowsTunnelRequest{Config: profile, Token: testToken, TunnelHTTPS: true}
	if json.NewEncoder(stdin).Encode(request) != nil {
		t.Fatal("could not write test profile")
	}
	decoder := json.NewDecoder(stdout)
	type reply struct {
		Status      string `json:"status"`
		Port        int    `json:"port"`
		RXBytes     int64  `json:"rxBytes"`
		TXBytes     int64  `json:"txBytes"`
		HandshakeMS int64  `json:"handshakeMs"`
	}
	read := func() reply {
		t.Helper()
		var result reply
		if decoder.Decode(&result) != nil {
			t.Fatal("could not read helper reply")
		}
		return result
	}
	ready := read()
	if ready.Status != "ready" || ready.Port <= 0 || ready.Port > 65535 {
		t.Fatal("helper did not configure its listener")
	}
	proxy, err := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", ready.Port))
	if err != nil {
		t.Fatal(err)
	}
	rejected, err := proxyClient(t, proxy, false).Get(mediaURL)
	if err != nil || rejected.StatusCode != http.StatusProxyAuthRequired {
		t.Fatal("helper allowed an unauthenticated request")
	}
	rejected.Body.Close()
	_, _ = io.WriteString(stdin, "stats\n")
	if stats := read(); stats.Status != "stats" || stats.RXBytes != 0 || stats.TXBytes != 0 || stats.HandshakeMS != 0 {
		t.Fatal("unauthenticated request reached the WireGuard interface")
	}
	ranged, _ := http.NewRequest(http.MethodGet, mediaURL, nil)
	ranged.Header.Set("Range", "bytes=0-6")
	response, err := proxyClient(t, proxy, true).Do(ranged)
	if err != nil {
		t.Fatal("helper did not reach WireGuard fixture")
	}
	data, err := io.ReadAll(response.Body)
	response.Body.Close()
	if err != nil || response.StatusCode != http.StatusPartialContent || string(data) != "fixture" {
		t.Fatal("helper changed the protected range response")
	}
	_, _ = io.WriteString(stdin, "stats\n")
	if stats := read(); stats.Status != "stats" || stats.RXBytes <= 0 || stats.TXBytes <= 0 || stats.HandshakeMS <= 0 {
		t.Fatal("helper did not report a real handshake and payload transport")
	}
	c, err := (&net.Dialer{}).DialContext(ctx, "tcp", proxy.Host)
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(4 * time.Second))
	auth := base64.StdEncoding.EncodeToString([]byte("nuvio:" + testToken))
	_, _ = io.WriteString(c, "CONNECT 10.253.18.1:8080 HTTP/1.1\r\nHost: 10.253.18.1:8080\r\nProxy-Authorization: Basic "+auth+"\r\n\r\n")
	opaque := bufio.NewReader(c)
	status, err := http.ReadResponse(opaque, &http.Request{Method: http.MethodConnect})
	if err != nil || status.StatusCode != http.StatusOK {
		t.Fatal("protected CONNECT did not reach the peer")
	}
	_, _ = io.WriteString(c, "GET /clip HTTP/1.1\r\nHost: 10.253.18.1\r\n\r\n")
	status, err = http.ReadResponse(opaque, &http.Request{Method: http.MethodGet})
	if err != nil || status.StatusCode != http.StatusOK {
		t.Fatal("opaque CONNECT payload did not reach the peer")
	}
	data, err = io.ReadAll(status.Body)
	status.Body.Close()
	if err != nil || string(data) != "fixture-video" {
		t.Fatal("opaque CONNECT payload changed")
	}
	// An authenticated request must not use the operating system's loopback.
	loopback, err := proxyClient(t, proxy, true).Get("http://" + proxy.Host + "/clip")
	if err != nil || loopback.StatusCode != http.StatusServiceUnavailable {
		t.Fatal("helper allowed a proxy loopback target")
	}
	loopback.Body.Close()
	// The fixture peer cannot reach the probe endpoints. The helper must remain
	// unverified within its deadline, including when it has a recent handshake.
	started := time.Now()
	_, _ = io.WriteString(stdin, "probe\n")
	if read().Status != "unverified" || time.Since(started) > 10*time.Second {
		t.Fatal("a handshake alone authorized the connection or the probe did not end")
	}
	_, _ = io.WriteString(stdin, "stop\n")
	if read().Status != "stopped" || child.Wait() != nil {
		t.Fatal("helper did not stop cleanly")
	}
	_ = c.SetDeadline(time.Now().Add(time.Second))
	if _, err := c.Read(make([]byte, 1)); !errors.Is(err, io.EOF) {
		t.Fatal("helper left an existing CONNECT stream open")
	}
}

func runOptionalAdapterFixture(t *testing.T, ctx context.Context, executable, profile, mediaURL string) {
	t.Helper()
	value := os.Getenv("NUVIO_WINDOWS_WIREGUARD_CLIENT_JSON")
	if value == "" {
		return
	}
	var command []string
	if json.Unmarshal([]byte(value), &command) != nil || len(command) == 0 || command[0] == "" {
		t.Fatal("invalid optional JVM fixture command")
	}
	path := filepath.Join(t.TempDir(), "synthetic-wireguard.conf")
	if err := os.WriteFile(path, []byte(profile), 0600); err != nil {
		t.Fatal("could not write synthetic profile")
	}
	t.Run("JVM_interop", func(t *testing.T) {
		args := append(command[1:], executable, path, mediaURL)
		result, err := exec.CommandContext(ctx, command[0], args...).CombinedOutput()
		if err != nil {
			t.Fatalf("headless JVM interop failed: %s", result)
		}
		t.Log("headless JVM adapter fixture succeeded")
	})
}
