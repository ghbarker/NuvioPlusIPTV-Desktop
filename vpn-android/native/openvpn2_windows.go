//go:build windows && nuvio_windows_vpn

// Copyright (C) 2026 ghbarker
// Originally developed for Nuvio + IPTV
// SPDX-License-Identifier: GPL-3.0-only

package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"golang.org/x/sys/windows"
	"io"
	"net/netip"
	"os"
	"os/exec"
	"strconv"
	"strings"
	"syscall"
	"time"
)

// ProfileImport and OpenVpnEnginePolicy check the profile in the app first.
// The engine is a separate program using private inherited packet pipes.
func compatConfig(req windowsTunnelRequest) ([]byte, bool, bool) {
	var cfg bytes.Buffer
	var block string
	var login, frag bool
	for _, line := range strings.Split(req.Config, "\n") {
		text := strings.TrimSpace(line)
		if text == "" || strings.HasPrefix(text, "#") || strings.HasPrefix(text, ";") {
			continue
		}
		if len(text) > 250 || strings.ContainsAny(text, "\r\x00\x1a") {
			return nil, false, false
		}
		if block != "" {
			if text == "</"+block+">" {
				block = ""
			} else if strings.HasPrefix(text, "<") {
				return nil, false, false
			}
			cfg.WriteString(text + "\n")
			continue
		}
		text = strings.TrimPrefix(text, "--")
		fields := strings.Fields(text)
		if len(fields) == 0 {
			return nil, false, false
		}
		key := fields[0]
		switch key {
		case "<ca>", "<cert>", "<key>", "<tls-auth>", "<tls-crypt>", "<tls-crypt-v2>", "<extra-certs>":
			if text != key {
				return nil, false, false
			}
			block = strings.Trim(key, "<>")
		case "auth-user-pass":
			if login || text != key {
				return nil, false, false
			}
			login = true
			continue
		case "fragment":
			frag = true
		case "dev", "dev-type", "verb", "mute", "route-method", "route-delay", "redirect-gateway", "persist-tun":
			continue
		case "client", "tls-client", "pull", "nobind", "persist-key", "remote", "proto", "remote-random", "remote-random-hostname", "port", "rport", "resolv-retry", "connect-retry", "connect-retry-max", "connect-timeout", "server-poll-timeout", "tls-timeout", "hand-window", "tran-window", "ping", "ping-restart", "ping-exit", "reneg-sec", "reneg-bytes", "reneg-pkts", "keepalive", "explicit-exit-notify", "sndbuf", "rcvbuf", "tun-mtu", "mssfix", "cipher", "data-ciphers", "data-ciphers-fallback", "ncp-ciphers", "auth", "tls-version-min", "tls-version-max", "tls-cipher", "tls-ciphersuites", "remote-cert-tls", "remote-cert-ku", "remote-cert-eku", "verify-x509-name", "key-direction", "auth-nocache", "auth-retry", "float", "fast-io", "mute-replay-warnings", "dhcp-option", "allow-compression", "peer-fingerprint":
		default:
			return nil, false, false
		}
		cfg.WriteString(text + "\n")
	}
	if !frag || block != "" {
		return nil, false, false
	}
	if login {
		if req.Validate {
			cfg.WriteString("auth-user-pass\n")
		} else {
			for _, val := range []string{req.Username, req.Password} {
				if val == "" || strings.ContainsAny(val, "\n\r\x00\x1a") || strings.Contains(val, "</") {
					return nil, false, false
				}
			}
			cfg.WriteString("<auth-user-pass>\n" + req.Username + "\n" + req.Password + "\n</auth-user-pass>\n")
		}
	}
	return cfg.Bytes(), login, true
}

func compatCommand(ctx context.Context, path string, config []byte) *exec.Cmd {
	cmd := exec.CommandContext(ctx, path, "--config", "stdin", "--dev", "null", "--disable-dco", "--route-noexec", "--ifconfig-noexec", "--script-security", "0", "--verb", "0", "--remap-usr1", "SIGTERM", "--connect-retry-max", "1")
	cmd.Stdin = bytes.NewReader(config)
	cmd.Env = []string{"SystemRoot=" + os.Getenv("SystemRoot"), "WINDIR=" + os.Getenv("WINDIR")}
	cmd.SysProcAttr = &syscall.SysProcAttr{HideWindow: true, CreationFlags: windows.CREATE_NO_WINDOW}
	return cmd
}

func runCompatibility(req windowsTunnelRequest, reader *bufio.Reader, encoder *json.Encoder, path string) int {
	if _, err := os.Stat(path); err != nil {
		tunnelStatus(encoder, "engine_unavailable")
		return 1
	}
	config, login, ok := compatConfig(req)
	if !ok {
		tunnelStatus(encoder, "invalid_profile")
		return 1
	}
	defer clear(config)
	if req.Validate {
		ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
		defer cancel()
		cmd := compatCommand(ctx, path, config)
		cmd.Env = append(cmd.Env, "NUVIO_VALIDATE_ONLY=1")
		if cmd.Run() != nil {
			tunnelStatus(encoder, "invalid_profile")
			return 1
		}
		if encoder.Encode(map[string]any{"status": "valid", "credentialsRequired": login}) != nil {
			return 1
		}
		return 0
	}
	tunnel, err := startHTTPTunnel(tunnelInput{Token: req.Token, TunnelHTTPS: req.TunnelHTTPS}, windowsProxyPreparation)
	if err != nil {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	defer tunnel.close()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	child := &compatChild{ctx: ctx, cancel: cancel, cmd: compatCommand(ctx, path, config), pending: make(chan []byte, 128)}
	session, err := attachOpenVPNWindows(tunnel, child, openVPNOptions{})
	if err != nil {
		tunnelStatus(encoder, "startup_failed")
		return 1
	}
	return serveWindowsOpenVPN(reader, encoder, session, tunnel, openVPNOptions{})
}

type compatChild struct {
	ctx     context.Context
	cancel  context.CancelFunc
	cmd     *exec.Cmd
	pending chan []byte
}

func (c *compatChild) create(_ openVPNOptions, callbacks openVPNCallbacks) uintptr {
	return callbacks.owner
}
func (c *compatChild) stop(_ uintptr) { c.cancel() }
func (c *compatChild) free(_ uintptr) {}
func (c *compatChild) send(_ uintptr, p []byte) bool {
	data := make([]byte, len(p)+4)
	binary.LittleEndian.PutUint32(data, uint32(len(p)))
	copy(data[4:], p)
	select {
	case c.pending <- data:
		return true
	default:
		return false
	}
}
func (c *compatChild) run(id uintptr) {
	session := openVPNSession(id)
	if session == nil {
		return
	}
	incoming, tx, err := os.Pipe()
	if err != nil {
		return
	}
	defer incoming.Close()
	defer tx.Close()
	rx, outgoing, err := os.Pipe()
	if err != nil {
		return
	}
	defer rx.Close()
	defer outgoing.Close()
	for _, pair := range []struct {
		name string
		f    *os.File
	}{{"NUVIO_PACKET_IN", incoming}, {"NUVIO_PACKET_OUT", outgoing}} {
		h := syscall.Handle(pair.f.Fd())
		if windows.SetHandleInformation(windows.Handle(h), windows.HANDLE_FLAG_INHERIT, windows.HANDLE_FLAG_INHERIT) != nil {
			return
		}
		c.cmd.SysProcAttr.AdditionalInheritedHandles = append(c.cmd.SysProcAttr.AdditionalInheritedHandles, h)
		c.cmd.Env = append(c.cmd.Env, pair.name+"="+strconv.FormatUint(uint64(h), 10))
	}
	if c.cmd.Start() != nil {
		return
	}
	incoming.Close()
	outgoing.Close()
	defer c.cmd.Wait()
	defer c.cancel()
	go func() {
		for {
			select {
			case <-c.ctx.Done():
				return
			case packet := <-c.pending:
				if _, err := tx.Write(packet); err != nil {
					c.cancel()
					return
				}
			}
		}
	}()
	var cfg [3]uint32
	if binary.Read(rx, binary.LittleEndian, &cfg) != nil || cfg[0] == 0 || cfg[2] == 0 || cfg[2] > 8 {
		return
	}
	ip := func(s uint32) string {
		return netip.AddrFrom4([4]byte{byte(s >> 24), byte(s >> 16), byte(s >> 8), byte(s)}).String()
	}
	dns := make([]string, cfg[2])
	for i := range dns {
		var addr uint32
		if binary.Read(rx, binary.LittleEndian, &addr) != nil {
			return
		}
		dns[i] = ip(addr)
	}
	if !session.configure([]string{ip(cfg[0]) + "/32"}, dns, int(cfg[1])) {
		return
	}
	session.event(openVPNConnected, 1)
	buf := make([]byte, maxOpenVPNPacket)
	for {
		var size uint32
		if binary.Read(rx, binary.LittleEndian, &size) != nil || size < 20 || size > maxOpenVPNPacket {
			return
		}
		if _, err := io.ReadFull(rx, buf[:size]); err != nil {
			return
		}
		session.receive(buf[:size])
	}
}
