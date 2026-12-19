//go:build windows && nuvio_windows_vpn

package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

const (
	maxWindowsVPNRequest  = 6*windowsProfileLimit + (32 << 10)
	maxOpenVPNCredentials = 4096
	openVPNStartupTimeout = 27 * time.Second
)

type windowsTunnelRequest struct {
	Config             string `json:"config"`
	Token              string `json:"token"`
	TunnelHTTPS        bool   `json:"tunnelHttps"`
	Validate           bool   `json:"validate"`
	Protocol           string `json:"protocol"`
	Username           string `json:"username"`
	Password           string `json:"password"`
	ClientCertOptional bool   `json:"clientCertOptional"`
	AllowLegacyCBC     bool   `json:"allowLegacyCbc"`
}

func main() {
	os.Exit(runWindowsTunnel(os.Stdin, os.Stdout))
}

func runWindowsTunnel(input io.Reader, output io.Writer) int {
	reader := bufio.NewReaderSize(input, 4096)
	encoder := json.NewEncoder(output)
	var request windowsTunnelRequest
	payload, ok := readWindowsTunnelLine(reader, maxWindowsVPNRequest)
	if !ok || !utf8.Valid(payload) {
		clear(payload)
		tunnelStatus(encoder, "invalid_input")
		return 1
	}
	decoder := json.NewDecoder(bytes.NewReader(payload))
	decoder.DisallowUnknownFields()
	err := decoder.Decode(&request)
	extra := decoder.Decode(new(any))
	clear(payload)
	if err != nil || extra != io.EOF || (!request.Validate && !windowsProxyToken(request.Token)) {
		tunnelStatus(encoder, "invalid_input")
		return 1
	}

	switch request.Protocol {
	case "", "wireguard":
		if request.Username != "" || request.Password != "" || request.ClientCertOptional || request.AllowLegacyCBC {
			tunnelStatus(encoder, "invalid_input")
			return 1
		}
		return runWindowsWireGuard(request, reader, encoder)
	case "openvpn", "openvpn2":
		return runWindowsOpenVPN(request, reader, encoder)
	default:
		tunnelStatus(encoder, "invalid_input")
		return 1
	}
}

func runWindowsWireGuard(request windowsTunnelRequest, reader *bufio.Reader, encoder *json.Encoder) int {
	profile, err := parseWindowsWireGuardProfile(request.Config)
	if err != nil {
		tunnelStatus(encoder, "invalid_profile")
		return 1
	}
	if request.Validate {
		if tunnelStatus(encoder, "valid") {
			return 0
		}
		return 1
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	wireGuard, err := profile.resolvedInput(ctx)
	cancel()
	if err != nil {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	wireGuard.Token, wireGuard.TunnelHTTPS = request.Token, request.TunnelHTTPS
	tunnel, err := startHTTPTunnel(wireGuard, windowsProxyPreparation)
	if err != nil {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	defer tunnel.close()
	if encoder.Encode(map[string]any{"status": "ready", "port": tunnel.port()}) != nil {
		return 1
	}
	commands, stopReading := windowsTunnelCommands(reader)
	defer stopReading()
	return runTunnelCommands(tunnel, nil, commands, encoder)
}

// Callers preflight the supplied self-contained OpenVPN3 config through ProfileImport.
// Native evaluation revalidates it before binding the local proxy or connecting to the peer.
func runWindowsOpenVPN(request windowsTunnelRequest, reader *bufio.Reader, encoder *json.Encoder) int {
	if len(request.Config) == 0 || len(request.Config) > windowsProfileLimit || strings.IndexByte(request.Config, 0) >= 0 {
		tunnelStatus(encoder, "invalid_profile")
		return 1
	}
	if len(request.Username) > maxOpenVPNCredentials || len(request.Password) > maxOpenVPNCredentials ||
		strings.IndexByte(request.Username, 0) >= 0 || strings.IndexByte(request.Password, 0) >= 0 {
		tunnelStatus(encoder, "invalid_input")
		return 1
	}
	executable, err := os.Executable()
	if err != nil {
		tunnelStatus(encoder, "engine_unavailable")
		return 1
	}
	if request.Protocol == "openvpn2" {
		return runCompatibility(request, reader, encoder, filepath.Join(filepath.Dir(executable), "nuvio-openvpn2.exe"))
	}
	backend, err := loadOpenVPNLibrary(filepath.Join(filepath.Dir(executable), "nuvio-openvpn3-win.dll"))
	if err != nil {
		tunnelStatus(encoder, "engine_unavailable")
		return 1
	}
	defer backend.library.Release()
	options := openVPNOptions{
		profile: []byte(request.Config), username: []byte(request.Username), password: []byte(request.Password),
		certOptional: request.ClientCertOptional, legacyCBC: request.AllowLegacyCBC,
	}
	defer clear(options.profile)
	defer clear(options.username)
	defer clear(options.password)
	kind := backend.evaluate(options)
	if kind != 1 && kind != 2 {
		tunnelStatus(encoder, "invalid_profile")
		return 1
	}
	if request.Validate {
		if encoder.Encode(map[string]any{"status": "valid", "credentialsRequired": kind == 2}) == nil {
			return 0
		}
		return 1
	}
	if kind == 2 && (len(options.username) == 0 || len(options.password) == 0) {
		tunnelStatus(encoder, "credentials_required")
		return 1
	}

	tunnel, err := startHTTPTunnel(tunnelInput{Token: request.Token, TunnelHTTPS: request.TunnelHTTPS}, windowsProxyPreparation)
	if err != nil {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	defer tunnel.close()
	session, err := attachOpenVPNWindows(tunnel, backend, options)
	if err != nil {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	return serveWindowsOpenVPN(reader, encoder, session, tunnel, options)
}

func serveWindowsOpenVPN(reader *bufio.Reader, encoder *json.Encoder, session *openVPNPacketBridge, tunnel *httpTunnel, options openVPNOptions) int {
	// The DLL has copied the profile and credentials synchronously. Do not keep another
	// byte buffer containing them for the duration of playback.
	clear(options.profile)
	clear(options.username)
	clear(options.password)

	commands, stopReading := windowsTunnelCommands(reader)
	defer stopReading()
	timer := time.NewTimer(openVPNStartupTimeout)
	defer timer.Stop()
	select {
	case result := <-session.firstResult:
		if result != "ready" {
			tunnelStatus(encoder, result)
			return 1
		}
	case command, ok := <-commands:
		if !ok {
			return 0
		}
		if command == "stop" {
			tunnel.close()
			tunnelStatus(encoder, "stopped")
			return 0
		}
		tunnelStatus(encoder, "bad_command")
		return 1
	case <-timer.C:
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	if !session.connected() {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	if encoder.Encode(map[string]any{"status": "ready", "port": tunnel.port(), "connected": true}) != nil {
		return 1
	}
	return runTunnelCommands(tunnel, session, commands, encoder)
}

func windowsTunnelCommands(reader *bufio.Reader) (<-chan string, func()) {
	commands := make(chan string)
	stopped := make(chan struct{})
	go func() {
		defer close(commands)
		for {
			command, ok := readWindowsTunnelLine(reader, 16)
			if !ok {
				return
			}
			select {
			case commands <- string(command):
			case <-stopped:
				return
			}
		}
	}()
	return commands, func() { close(stopped) }
}

func runTunnelCommands(tunnel *httpTunnel, openVPN *openVPNPacketBridge, commands <-chan string, encoder *json.Encoder) int {
	for command := range commands {
		switch command {
		case "stats":
			rx, tx, handshake := tunnel.stats()
			reply := map[string]any{"status": "stats", "rxBytes": rx, "txBytes": tx, "handshakeMs": handshake}
			if openVPN != nil {
				reply["rxBytes"], reply["txBytes"], reply["connected"] = openVPN.rx.Load(), openVPN.tx.Load(), openVPN.connected()
			}
			if encoder.Encode(reply) != nil {
				return 1
			}
		case "probe":
			result := tunnel.probeDetailed()
			if result == probeOK {
				if !tunnelStatus(encoder, probeOK) {
					return 1
				}
			} else if encoder.Encode(map[string]string{"status": "unverified", "detail": result}) != nil {
				return 1
			}
		case "stop":
			tunnel.close()
			tunnelStatus(encoder, "stopped")
			return 0
		default:
			if !tunnelStatus(encoder, "bad_command") {
				return 1
			}
		}
	}
	return 0
}

func tunnelStatus(output *json.Encoder, code string) bool {
	return output.Encode(map[string]string{"status": code}) == nil
}
func readWindowsTunnelLine(reader *bufio.Reader, limit int) ([]byte, bool) {
	var line []byte
	for {
		segment, partial, err := reader.ReadLine()
		if err != nil || len(segment) > limit-len(line) {
			clear(line)
			return nil, false
		}
		line = append(line, segment...)
		if !partial {
			return line, true
		}
	}
}

func windowsProxyToken(token string) bool {
	if len(token) < 32 || len(token) > 64 {
		return false
	}
	for _, character := range token {
		if (character < 'a' || character > 'z') && (character < 'A' || character > 'Z') &&
			(character < '0' || character > '9') && character != '-' && character != '_' {
			return false
		}
	}
	return true
}

func windowsProxyPreparation(_ context.Context, address string) playbackPreparation {
	target, err := url.Parse(address)
	if err != nil || (target.Scheme != "http" && target.Scheme != "https") || target.Opaque != "" ||
		target.Hostname() == "" || target.User != nil || target.Fragment != "" {
		return blockPlayback
	}
	host := strings.TrimSuffix(target.Hostname(), ".")
	if strings.EqualFold(host, "localhost") {
		return blockPlayback
	}
	if address, err := netip.ParseAddr(host); err == nil {
		address = address.Unmap()
		if address.IsLoopback() || address.IsUnspecified() || address.IsMulticast() || address.Zone() != "" {
			return blockPlayback
		}
	} else if strings.Trim(host, "0123456789.") == "" {
		// Reject non-canonical numeric names that a system resolver may treat as local.
		return blockPlayback
	}
	if port := target.Port(); port != "" {
		number, err := strconv.ParseUint(port, 10, 16)
		if err != nil || number == 0 {
			return blockPlayback
		}
	}
	return useProxyScope
}
