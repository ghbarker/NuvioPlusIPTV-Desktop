//go:build windows && nuvio_windows_vpn

package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"strings"
	"testing"
	"time"
)

func TestWindowsHelperDiscriminatesProtocols(t *testing.T) {
	for _, request := range []string{
		`{"protocol":"other","validate":true}`,
		`{"protocol":"wireguard","validate":true,"username":"unrelated"}`,
		`{"protocol":"wireguard","validate":true,"allowLegacyCbc":true}`,
		`{"protocol":"openvpn","validate":true,"config":"client","username":"invalid\u0000credential"}`,
	} {
		var output bytes.Buffer
		exit := runWindowsTunnel(strings.NewReader(request+"\n"), &output)
		if exit == 0 || output.String() != "{\"status\":\"invalid_input\"}\n" {
			t.Fatal("unrecognized protocol or conflicting credentials did not fail closed")
		}
	}
}

func TestWindowsPackagedOpenVPNHelper(t *testing.T) {
	executable := os.Getenv("NUVIO_WINDOWS_OPENVPN_HELPER")
	profilePath := os.Getenv("NUVIO_WINDOWS_OPENVPN_PROFILE")
	if executable == "" || profilePath == "" {
		t.Skip("set NUVIO_WINDOWS_OPENVPN_HELPER and NUVIO_WINDOWS_OPENVPN_PROFILE to test the packaged helper")
	}
	profile, err := os.ReadFile(profilePath)
	if err != nil {
		t.Fatal(err)
	}
	defer clear(profile)
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()

	type controlReply struct {
		Status              string `json:"status"`
		Port                int    `json:"port"`
		Connected           bool   `json:"connected"`
		CredentialsRequired bool   `json:"credentialsRequired"`
		RXBytes             int64  `json:"rxBytes"`
		TXBytes             int64  `json:"txBytes"`
	}
	request := windowsTunnelRequest{Config: string(profile), Protocol: "openvpn", Validate: true}
	validate := func(request windowsTunnelRequest) (controlReply, error) {
		t.Helper()
		payload, err := json.Marshal(request)
		if err != nil {
			t.Fatal(err)
		}
		defer clear(payload)
		child := exec.CommandContext(ctx, executable)
		child.Stdin = bytes.NewReader(payload)
		data, err := child.Output()
		var result controlReply
		if json.Unmarshal(data, &result) != nil {
			t.Fatal("invalid native validation response")
		}
		return result, err
	}
	if validation, err := validate(request); err != nil || validation.Status != "valid" || validation.CredentialsRequired {
		t.Fatal("helper refused the synthetic certificate profile")
	}
	withCredentials := request
	withCredentials.Config += "\nauth-user-pass\n"
	if validation, err := validate(withCredentials); err != nil || validation.Status != "valid" || !validation.CredentialsRequired {
		t.Fatal("helper did not recognize the username/password requirement")
	}
	withCredentials.Validate, withCredentials.Token = false, testToken
	if validation, err := validate(withCredentials); err == nil || validation.Status != "credentials_required" {
		t.Fatal("missing OpenVPN credentials did not return the expected startup error")
	}

	// A UDP listener that never replies keeps the real engine in startup. Closing
	// the owner's pipe must stop that native run without waiting for its timeout.
	unresponsive, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer unresponsive.Close()
	early := request
	early.Validate, early.Token = false, testToken
	lines := strings.Split(early.Config, "\n")
	for index, line := range lines {
		if strings.HasPrefix(line, "remote ") {
			_, port, _ := net.SplitHostPort(unresponsive.LocalAddr().String())
			lines[index] = "remote 127.0.0.1 " + port
		}
	}
	early.Config = strings.Join(lines, "\n")
	earlyContext, earlyCancel := context.WithTimeout(ctx, 3*time.Second)
	defer earlyCancel()
	earlyProcess := exec.CommandContext(earlyContext, executable)
	message, err := json.Marshal(early)
	if err != nil {
		t.Fatal(err)
	}
	earlyProcess.Stdin = bytes.NewReader(append(message, '\n'))
	if output, err := earlyProcess.Output(); err != nil || len(output) != 0 {
		t.Fatal("closing stdin did not retire the pending OpenVPN startup")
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
			child.Wait()
		}
	}()
	request.Validate, request.Token, request.TunnelHTTPS = false, testToken, true
	if json.NewEncoder(stdin).Encode(request) != nil {
		t.Fatal("could not send synthetic profile")
	}
	decoder := json.NewDecoder(stdout)
	read := func() controlReply {
		t.Helper()
		var result controlReply
		if decoder.Decode(&result) != nil {
			t.Fatal("could not read OpenVPN helper reply")
		}
		return result
	}
	ready := read()
	if ready.Status != "ready" || !ready.Connected || ready.Port <= 0 || ready.Port > 65535 {
		t.Fatal("helper returned readiness before an authenticated native generation")
	}
	proxy, err := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", ready.Port))
	if err != nil {
		t.Fatal(err)
	}

	if media := os.Getenv("NUVIO_WINDOWS_OPENVPN_MEDIA_URL"); media != "" {
		result, err := proxyClient(t, proxy, true).Get(media)
		if err != nil {
			t.Fatal("protected HTTP did not reach the OpenVPN server fixture")
		}
		content, err := io.ReadAll(io.LimitReader(result.Body, 1024))
		result.Body.Close()
		if err != nil || result.StatusCode != http.StatusOK || string(content) != "fixture-video" {
			t.Fatal("the OpenVPN helper changed the synthetic HTTP response")
		}
		_, _ = io.WriteString(stdin, "stats\n")
		stats := read()
		if stats.Status != "stats" || stats.TXBytes <= 0 || stats.RXBytes <= 0 || !stats.Connected {
			t.Fatal("helper did not report bidirectional OpenVPN packets")
		}
		t.Log("packaged helper carried bidirectional HTTP through native OpenVPN3")
	}

	// Both loopback fixtures intentionally have no egress to public verification sites.
	_, _ = io.WriteString(stdin, "probe\n")
	if probe := read(); probe.Status != "unverified" {
		t.Fatal("OpenVPN connected status was mistaken for tunneled HTTPS verification")
	}
	_, _ = io.WriteString(stdin, "stop\n")
	if read().Status != "stopped" || child.Wait() != nil {
		t.Fatal("OpenVPN helper did not retire and exit")
	}
}
