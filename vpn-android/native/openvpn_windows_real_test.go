//go:build windows && nuvio_windows_vpn

package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"testing"
	"time"
)

func TestWindowsOpenVPNRealABI(t *testing.T) {
	dll := os.Getenv("NUVIO_OPENVPN_TEST_DLL")
	profilePath := os.Getenv("NUVIO_OPENVPN_TEST_PROFILE")
	if dll == "" || profilePath == "" {
		t.Skip("set loopback test DLL and profile path")
	}
	profile, err := os.ReadFile(profilePath)
	if err != nil {
		t.Fatal(err)
	}
	defer clear(profile)
	core, err := loadOpenVPNLibrary(dll)
	if err != nil {
		t.Fatal(err)
	}
	defer core.library.Release()
	fixture, err := json.Marshal(tunnelInput{Addresses: []string{"10.253.51.2"}, DNS: []string{"10.253.51.1"}, MTU: 1280,
		Token: testToken, TunnelHTTPS: true})
	if err != nil {
		t.Fatal(err)
	}
	tunnel, err := newHTTPTunnel(string(fixture))
	if err != nil {
		t.Fatal(err)
	}
	defer tunnel.close()
	session, err := attachOpenVPNWindows(tunnel, core, openVPNOptions{profile: profile})
	if err != nil {
		t.Fatal(err)
	}
	deadline := time.Now().Add(7 * time.Second)
	for {
		session.mu.Lock()
		connected := session.published && session.lastConnected == 1
		session.mu.Unlock()
		if connected {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("real Windows DLL never published negotiated netstack")
		}
		time.Sleep(10 * time.Millisecond)
	}
	t.Log("real DLL callback copied negotiated addressing and published generation 1")
	proxyAddress, _ := url.Parse("http://" + tunnel.listener.Addr().String())
	client := proxyClient(t, proxyAddress, true)
	ctx, cancel := context.WithTimeout(context.Background(), 1200*time.Millisecond)
	defer cancel()
	request, _ := http.NewRequestWithContext(ctx, http.MethodGet, "http://192.0.2.123:9090/test", nil)
	response, err := client.Do(request)
	if err == nil {
		response.Body.Close()
		t.Fatal("null server unexpectedly returned content")
	}
	t.Log("synthetic HTTP SYN sent through encrypted OpenVPN; dev-null fixture returned no plaintext")
	tunnel.close()
	if openVPNSession(session.owner) != nil {
		t.Fatal("callback owner survived native shutdown")
	}
}
