//go:build windows && nuvio_windows_vpn

package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"unicode/utf8"
)

const windowsProfileLimit = 1 << 20

var invalidWireGuardProfile = errors.New("invalid WireGuard profile")

type windowsWireGuardProfile struct {
	input      tunnelInput
	remoteHost string
	remotePort uint16
}

func parseWindowsWireGuardProfile(text string) (windowsWireGuardProfile, error) {
	profile := windowsWireGuardProfile{}
	if len(text) > windowsProfileLimit || !utf8.ValidString(text) || strings.ContainsAny(text, "\x00") {
		return profile, invalidWireGuardProfile
	}
	sections, err := wireGuardSections(strings.TrimPrefix(text, "\uFEFF"))
	if err != nil {
		return profile, err
	}
	iface, peer := sections[0], sections[1]
	privateKey, ok := wireGuardKey(iface["privatekey"])
	if !ok {
		return profile, invalidWireGuardProfile
	}
	publicKey, ok := wireGuardKey(peer["publickey"])
	if !ok {
		return profile, invalidWireGuardProfile
	}
	profile.input.Addresses, err = wireGuardAddressList(iface["address"], true)
	if err != nil {
		return profile, err
	}
	profile.input.DNS, err = wireGuardAddressList(iface["dns"], false)
	if err != nil {
		return profile, err
	}
	if profile.remoteHost, profile.remotePort, err = wireGuardEndpoint(peer["endpoint"]); err != nil {
		return profile, err
	}
	mtu := 1280
	if value := iface["mtu"]; value != "" {
		mtu, err = strconv.Atoi(value)
		if err != nil || mtu < 1280 || mtu > 9000 {
			return profile, invalidWireGuardProfile
		}
	}
	profile.input.MTU = mtu

	var uapi strings.Builder
	uapi.WriteString("private_key=" + privateKey + "\nreplace_peers=true\npublic_key=" + publicKey + "\n")
	if value := peer["presharedkey"]; value != "" {
		key, ok := wireGuardKey(value)
		if !ok {
			return profile, invalidWireGuardProfile
		}
		uapi.WriteString("preshared_key=" + key + "\n")
	}
	if value := peer["persistentkeepalive"]; value != "" {
		if strings.EqualFold(value, "off") {
			value = "0"
		}
		interval, err := strconv.ParseUint(value, 10, 16)
		if err != nil {
			return profile, invalidWireGuardProfile
		}
		uapi.WriteString("persistent_keepalive_interval=" + strconv.FormatUint(interval, 10) + "\n")
	}
	needsIPv4, needsIPv6 := false, false
	for _, addresses := range [][]string{profile.input.Addresses, profile.input.DNS} {
		for _, address := range addresses {
			if netip.MustParseAddr(address).Is4() {
				needsIPv4 = true
			} else {
				needsIPv6 = true
			}
		}
	}
	allowIPv4, allowIPv6 := false, false
	allowed := strings.Split(peer["allowedips"], ",")
	if len(allowed) > 256 {
		return profile, invalidWireGuardProfile
	}
	for _, value := range allowed {
		prefix, err := wireGuardPrefix(strings.TrimSpace(value))
		if err != nil || prefix.Addr().Is4In6() || prefix.Addr().Zone() != "" {
			return profile, invalidWireGuardProfile
		}
		if prefix.Addr().Is4() {
			needsIPv4 = true
			allowIPv4 = allowIPv4 || prefix.Bits() == 0
		} else {
			needsIPv6 = true
			allowIPv6 = allowIPv6 || prefix.Bits() == 0
		}
		uapi.WriteString("allowed_ip=" + prefix.Masked().String() + "\n")
	}
	if (!allowIPv4 && !allowIPv6) || (needsIPv4 && !allowIPv4) || (needsIPv6 && !allowIPv6) {
		return profile, invalidWireGuardProfile
	}
	profile.input.UAPI = uapi.String()
	return profile, nil
}

func wireGuardSections(text string) ([2]map[string]string, error) {
	sections := [2]map[string]string{make(map[string]string), make(map[string]string)}
	allowed := [2]map[string]bool{
		{"privatekey": true, "address": true, "dns": true, "mtu": true},
		{"publickey": true, "presharedkey": true, "endpoint": true, "allowedips": true, "persistentkeepalive": true},
	}
	section := -1
	options := 0
	for line := range strings.SplitSeq(text, "\n") {
		if index := strings.IndexAny(line, "#;"); index >= 0 {
			line = line[:index]
		}
		line = strings.TrimSpace(line)
		switch strings.ToLower(line) {
		case "":
			continue
		case "[interface]":
			if section != -1 {
				return sections, invalidWireGuardProfile
			}
			section = 0
			continue
		case "[peer]":
			if section != 0 {
				return sections, invalidWireGuardProfile
			}
			section = 1
			continue
		}
		options++
		if section < 0 || options > 512 {
			return sections, invalidWireGuardProfile
		}
		key, value, found := strings.Cut(line, "=")
		key, value = strings.ToLower(strings.TrimSpace(key)), strings.TrimSpace(value)
		if !found || value == "" || !allowed[section][key] {
			return sections, invalidWireGuardProfile
		}
		if existing, repeated := sections[section][key]; repeated {
			if key != "address" && key != "dns" && key != "allowedips" {
				return sections, invalidWireGuardProfile
			}
			value = existing + "," + value
		}
		sections[section][key] = value
	}
	if section != 1 {
		return sections, invalidWireGuardProfile
	}
	return sections, nil
}

func wireGuardKey(text string) (string, bool) {
	decoded, err := base64.StdEncoding.Strict().DecodeString(text)
	defer clear(decoded)
	if err != nil || len(decoded) != 32 || bytes.Equal(decoded, make([]byte, 32)) {
		return "", false
	}
	return hex.EncodeToString(decoded), true
}

func wireGuardPrefix(text string) (netip.Prefix, error) {
	if strings.Contains(text, "/") {
		return netip.ParsePrefix(text)
	}
	address, err := netip.ParseAddr(text)
	return netip.PrefixFrom(address, address.BitLen()), err
}

func wireGuardAddressList(value string, allowPrefix bool) ([]string, error) {
	items := strings.Split(value, ",")
	if len(items) > 8 {
		return nil, invalidWireGuardProfile
	}
	addresses := make([]string, 0, len(items))
	for _, item := range items {
		item = strings.TrimSpace(item)
		if allowPrefix && strings.Contains(item, "/") {
			prefix, err := netip.ParsePrefix(item)
			if err != nil {
				return nil, invalidWireGuardProfile
			}
			item = prefix.Addr().String()
		}
		address, err := netip.ParseAddr(item)
		if err != nil || address.IsLoopback() || address.IsMulticast() || address.IsUnspecified() ||
			address.Is4In6() || address.Zone() != "" {
			return nil, invalidWireGuardProfile
		}
		addresses = append(addresses, address.String())
	}
	return addresses, nil
}

func wireGuardEndpoint(value string) (string, uint16, error) {
	host, portText, err := net.SplitHostPort(value)
	if err != nil {
		return "", 0, invalidWireGuardProfile
	}
	port, err := strconv.ParseUint(portText, 10, 16)
	if err != nil || port == 0 {
		return "", 0, invalidWireGuardProfile
	}
	if address, err := netip.ParseAddr(host); err == nil {
		if address.IsMulticast() || address.IsUnspecified() || address.Is4In6() || address.Zone() != "" {
			return "", 0, invalidWireGuardProfile
		}
		return address.String(), uint16(port), nil
	}
	host = strings.TrimSuffix(host, ".")
	if len(host) > 253 {
		return "", 0, invalidWireGuardProfile
	}
	for label := range strings.SplitSeq(host, ".") {
		if label == "" || len(label) > 63 || label[0] == '-' || label[len(label)-1] == '-' {
			return "", 0, invalidWireGuardProfile
		}
		for _, character := range label {
			if (character < 'a' || character > 'z') && (character < 'A' || character > 'Z') &&
				(character < '0' || character > '9') && character != '-' {
				return "", 0, invalidWireGuardProfile
			}
		}
	}
	return host, uint16(port), nil
}

func (p windowsWireGuardProfile) resolvedInput(ctx context.Context) (tunnelInput, error) {
	target, err := netip.ParseAddr(p.remoteHost)
	if err != nil {
		// Only the VPN endpoint is bootstrapped through the host resolver. Media DNS
		// belongs to the configured WireGuard netstack.
		resolved, err := net.DefaultResolver.LookupNetIP(ctx, "ip", p.remoteHost)
		if err != nil {
			return tunnelInput{}, errors.New("WireGuard endpoint unavailable")
		}
		for _, address := range resolved {
			address = address.Unmap()
			if address.IsValid() && !address.IsMulticast() && !address.IsUnspecified() && address.Zone() == "" {
				target = address
				break
			}
		}
	}
	if !target.IsValid() {
		return tunnelInput{}, errors.New("WireGuard endpoint unavailable")
	}
	p.input.UAPI += "endpoint=" + netip.AddrPortFrom(target, p.remotePort).String() + "\n"
	return p.input, nil
}
