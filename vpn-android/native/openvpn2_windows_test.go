//go:build windows && nuvio_windows_vpn

// Copyright (C) 2026 ghbarker
// Originally developed for Nuvio + IPTV
// SPDX-License-Identifier: GPL-3.0-only

package main

import (
	"strings"
	"testing"
)

func TestCompatibilityConfigOnlyForFragmentProfiles(t *testing.T) {
	client := "client\nproto udp\nremote example.invalid 1194\ndev tun\n"
	withFragment := client + "fragment 1300\n"
	for _, profile := range []string{client, withFragment + "auth-user-pass file\n",
		withFragment + "<key>\nmissing-end\n", withFragment + "up script\n", withFragment + "management localhost 1\n"} {
		if _, _, ok := compatConfig(windowsTunnelRequest{Config: profile}); ok {
			t.Fatal("Unsupported profile accepted")
		}
	}
	raw := withFragment + "auth-user-pass\n"
	cfg, login, ok := compatConfig(windowsTunnelRequest{Config: raw, Validate: true})
	if !ok || !login || strings.Contains(string(cfg), "dev tun") {
		t.Fatal("Invalid isolated configuration")
	}
	for _, secret := range []string{"", "bad\nvalue", "</auth-user-pass>"} {
		if _, _, ok := compatConfig(windowsTunnelRequest{Config: raw, Username: "test", Password: secret}); ok {
			t.Fatal("Invalid inline credentials")
		}
	}
	cfg, login, ok = compatConfig(windowsTunnelRequest{Config: raw, Username: "test", Password: "example"})
	if !ok || !login || !strings.Contains(string(cfg), "<auth-user-pass>\ntest\nexample\n</auth-user-pass>") {
		t.Fatal("Service login was not inlined")
	}
}
