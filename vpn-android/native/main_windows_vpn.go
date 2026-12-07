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
	"strconv"
	"strings"
	"time"
)

type windowsTunnelRequest struct {
	Config      string `json:"config"`
	Token       string `json:"token"`
	TunnelHTTPS bool   `json:"tunnelHttps"`
	Validate    bool   `json:"validate"`
}

func main() {
	os.Exit(runWindowsTunnel(os.Stdin, os.Stdout))
}

func runWindowsTunnel(input io.Reader, output io.Writer) int {
	reader := bufio.NewReaderSize(input, 4096)
	encoder := json.NewEncoder(output)
	status := func(code string) bool {
		return encoder.Encode(map[string]string{"status": code}) == nil
	}

	var request windowsTunnelRequest
	payload, ok := readWindowsTunnelLine(reader, 2*windowsProfileLimit+256)
	if !ok {
		status("invalid_input")
		return 1
	}
	decoder := json.NewDecoder(bytes.NewReader(payload))
	decoder.DisallowUnknownFields()
	err := decoder.Decode(&request)
	if err != nil || decoder.Decode(new(any)) != io.EOF {
		clear(payload)
		status("invalid_input")
		return 1
	}
	clear(payload)
	profile, err := parseWindowsWireGuardProfile(request.Config)
	if err != nil {
		status("invalid_profile")
		return 1
	}
	if request.Validate {
		if status("valid") {
			return 0
		}
		return 1
	}
	if !windowsProxyToken(request.Token) {
		status("invalid_input")
		return 1
	}
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	wireGuard, err := profile.resolvedInput(ctx)
	cancel()
	if err != nil {
		status("startup_failed")
		return 1
	}
	wireGuard.Token, wireGuard.TunnelHTTPS = request.Token, request.TunnelHTTPS
	tunnel, err := startHTTPTunnel(wireGuard, windowsProxyPreparation)
	if err != nil {
		status("startup_failed")
		return 1
	}
	defer tunnel.close()
	if encoder.Encode(map[string]any{"status": "ready", "port": tunnel.port()}) != nil {
		return 1
	}
	for {
		command, ok := readWindowsTunnelLine(reader, 16)
		if !ok {
			return 0
		}
		switch string(command) {
		case "stats":
			rx, tx, handshake := tunnel.stats()
			if encoder.Encode(map[string]any{
				"status": "stats", "rxBytes": rx, "txBytes": tx, "handshakeMs": handshake,
			}) != nil {
				return 1
			}
		case "probe":
			result := tunnel.probeDetailed()
			if result == probeOK {
				if !status(probeOK) {
					return 1
				}
			} else if encoder.Encode(map[string]string{"status": "unverified", "detail": result}) != nil {
				return 1
			}
		case "stop":
			tunnel.close()
			status("stopped")
			return 0
		default:
			if !status("bad_command") {
				return 1
			}
		}
	}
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
