//go:build windows && nuvio_windows_vpn

package main

import (
	"bytes"
	"context"
	"errors"
	"net"
	"net/http"
	"net/netip"
	"path/filepath"
	"runtime"
	"sync"
	"sync/atomic"
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.zx2c4.com/wireguard/tun"
	"nuvio-vpn-http/internal/netstack"
)

type openVPNOptions struct {
	profile, username, password []byte
	certOptional, legacyCBC     bool
}

type openVPNCallbacks struct{ owner, configure, packet, event uintptr }

type openVPNBackend interface {
	create(openVPNOptions, openVPNCallbacks) uintptr
	run(uintptr)
	stop(uintptr)
	send(uintptr, []byte) bool
	free(uintptr)
}

type openVPNLibrary struct {
	library                                                     *windows.DLL
	evalProc, createProc, runProc, stopProc, sendProc, freeProc *windows.Proc
}

func loadOpenVPNLibrary(path string) (*openVPNLibrary, error) {
	if !filepath.IsAbs(path) {
		return nil, errors.New("native OpenVPN engine path is not absolute")
	}
	// Limit dependency search to the packaged directory and Windows system DLLs.
	handle, err := windows.LoadLibraryEx(path, 0, windows.LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR|windows.LOAD_LIBRARY_SEARCH_SYSTEM32)
	if err != nil {
		return nil, errors.New("native OpenVPN engine unavailable")
	}
	dll := &windows.DLL{Name: path, Handle: handle}
	native := &openVPNLibrary{library: dll}
	for name, target := range map[string]**windows.Proc{
		"nuvio_ovpn3_eval": &native.evalProc, "nuvio_ovpn3_create": &native.createProc, "nuvio_ovpn3_run": &native.runProc,
		"nuvio_ovpn3_stop": &native.stopProc, "nuvio_ovpn3_send": &native.sendProc, "nuvio_ovpn3_free": &native.freeProc,
	} {
		*target, err = dll.FindProc(name)
		if err != nil {
			dll.Release()
			return nil, errors.New("native OpenVPN ABI unavailable")
		}
	}
	return native, nil
}

func (l *openVPNLibrary) evaluate(opts openVPNOptions) uintptr {
	if len(opts.profile) == 0 || len(opts.profile) > windowsProfileLimit || bytes.IndexByte(opts.profile, 0) >= 0 {
		return 0
	}
	result, _, _ := l.evalProc.Call(uintptr(unsafe.Pointer(&opts.profile[0])), uintptr(len(opts.profile)),
		abiBool(opts.certOptional), abiBool(opts.legacyCBC))
	runtime.KeepAlive(opts.profile)
	return uintptr(uint32(result))
}

func (l *openVPNLibrary) create(opts openVPNOptions, callbacks openVPNCallbacks) uintptr {
	if len(opts.profile) == 0 || len(opts.profile) > windowsProfileLimit ||
		bytes.IndexByte(opts.profile, 0) >= 0 || bytes.IndexByte(opts.username, 0) >= 0 ||
		bytes.IndexByte(opts.password, 0) >= 0 {
		return 0
	}
	user := append(append([]byte(nil), opts.username...), 0)
	pass := append(append([]byte(nil), opts.password...), 0)
	defer clear(user)
	defer clear(pass)
	handle, _, _ := l.createProc.Call(
		uintptr(unsafe.Pointer(&opts.profile[0])), uintptr(len(opts.profile)), abiBool(opts.certOptional),
		abiBool(opts.legacyCBC), uintptr(unsafe.Pointer(&user[0])), uintptr(unsafe.Pointer(&pass[0])),
		uintptr(unsafe.Pointer(&callbacks)),
	)
	runtime.KeepAlive(opts.profile)
	runtime.KeepAlive(callbacks)
	return handle
}
func (l *openVPNLibrary) run(handle uintptr)  { l.runProc.Call(handle) }
func (l *openVPNLibrary) stop(handle uintptr) { l.stopProc.Call(handle) }
func (l *openVPNLibrary) free(handle uintptr) { l.freeProc.Call(handle) }
func (l *openVPNLibrary) send(handle uintptr, packet []byte) bool {
	sent, _, _ := l.sendProc.Call(handle, uintptr(unsafe.Pointer(&packet[0])), uintptr(len(packet)))
	runtime.KeepAlive(packet)
	return uint32(sent) != 0
}
func abiBool(value bool) uintptr {
	if value {
		return 1
	}
	return 0
}

const (
	openVPNConnected    = 1
	openVPNDown         = 2
	openVPNAuthRejected = 3
	openVPNFailed       = 4
	openVPNStopped      = 5
	maxOpenVPNPacket    = 9000
)

var openVPNSessions sync.Map
var openVPNNext atomic.Uintptr
var configureOpenVPN = windows.NewCallback(func(owner, addresses, addressCount, dns, dnsCount, mtu uintptr) uintptr {
	session := openVPNSession(owner)
	// The C ABI defines MTU as a 32-bit unsigned even in a Win64 callback.
	mtu = uintptr(uint32(mtu))
	if session == nil {
		return 0
	}
	if mtu < 576 || mtu > maxOpenVPNPacket {
		session.event(openVPNDown, 0)
		return 0
	}
	local, ok := copyOpenVPNWords(addresses, addressCount)
	if !ok {
		session.event(openVPNDown, 0)
		return 0
	}
	resolvers, ok := copyOpenVPNWords(dns, dnsCount)
	if !ok {
		session.event(openVPNDown, 0)
		return 0
	}
	return abiBool(session.configure(local, resolvers, int(mtu)))
})
var receiveOpenVPN = windows.NewCallback(func(owner, data, count uintptr) uintptr {
	session := openVPNSession(owner)
	if session == nil || data == 0 || count < 20 || count > maxOpenVPNPacket {
		return 0
	}
	return abiBool(session.receive(unsafe.Slice((*byte)(unsafe.Pointer(data)), int(count))))
})
var notifyOpenVPN = windows.NewCallback(func(owner, event, generation uintptr) uintptr {
	event = uintptr(uint32(event))
	if session := openVPNSession(owner); session != nil {
		session.event(event, generation)
	}
	return 0
})

func openVPNSession(id uintptr) *openVPNPacketBridge {
	entry, ok := openVPNSessions.Load(id)
	if !ok {
		return nil
	}
	return entry.(*openVPNPacketBridge)
}

func copyOpenVPNWords(pointer, count uintptr) ([]string, bool) {
	if pointer == 0 || count == 0 || count > 8 {
		return nil, false
	}
	items := unsafe.Slice((**byte)(unsafe.Pointer(pointer)), int(count))
	result := make([]string, 0, count)
	for _, item := range items {
		if item == nil {
			return nil, false
		}
		var word []byte
		for index := 0; index < 80; index++ {
			value := *(*byte)(unsafe.Add(unsafe.Pointer(item), index))
			if value == 0 {
				break
			}
			word = append(word, value)
		}
		if len(word) == 0 || len(word) == 80 {
			return nil, false
		}
		result = append(result, string(word))
	}
	return result, true
}

type openVPNPacketBridge struct {
	tunnel        *httpTunnel
	backend       openVPNBackend
	handle, owner uintptr
	mu            sync.Mutex
	closed        bool
	configured    *openVPNGeneration
	lastConnected uintptr
	published     bool
	runDone       chan struct{}
	firstResult   chan string
	signalFirst   sync.Once
	rx, tx        atomic.Int64
	retirements   sync.WaitGroup
	once          sync.Once
}

func attachOpenVPNWindows(tunnel *httpTunnel, backend openVPNBackend, config openVPNOptions) (*openVPNPacketBridge, error) {
	session := &openVPNPacketBridge{tunnel: tunnel, backend: backend, runDone: make(chan struct{}), firstResult: make(chan string, 1)}
	session.owner = openVPNNext.Add(1)
	openVPNSessions.Store(session.owner, session)
	callbacks := openVPNCallbacks{session.owner, configureOpenVPN, receiveOpenVPN, notifyOpenVPN}
	session.handle = backend.create(config, callbacks)
	if session.handle == 0 {
		openVPNSessions.Delete(session.owner)
		return nil, errors.New("OpenVPN configuration rejected")
	}

	tunnel.mu.Lock()
	if tunnel.closed || tunnel.device != nil || tunnel.packetLink != nil {
		tunnel.mu.Unlock()
		backend.free(session.handle)
		openVPNSessions.Delete(session.owner)
		return nil, errors.New("session unavailable")
	}
	tunnel.packetLink = session
	tunnel.mu.Unlock()
	go func() {
		defer close(session.runDone)
		backend.run(session.handle)
		session.event(openVPNStopped, 0) // Also withdraw on an unexpected ABI return.
	}()
	return session, nil
}

func (s *openVPNPacketBridge) configure(addresses, dns []string, mtu int) bool {
	s.mu.Lock()
	s.withdraw()
	closed := s.closed
	s.mu.Unlock()
	if closed {
		return false
	}
	addresses = append([]string(nil), addresses...)
	for i, text := range addresses {
		prefix, err := netip.ParsePrefix(text)
		if err != nil || prefix.Addr().Is4In6() || (!prefix.Addr().Is4() && mtu < 1280) {
			return false
		}
		addresses[i] = prefix.Addr().String()
	}
	ips, err := parseAddresses(addresses)
	if err != nil {
		return false
	}
	resolvers, err := parseAddresses(dns)
	if err != nil {
		return false
	}
	dev, network, err := netstack.CreateNetTUN(ips, resolvers, mtu)
	if err != nil {
		return false
	}
	next := &openVPNGeneration{device: dev, inbound: make(chan []byte, 64), retired: make(chan struct{}),
		readDone: make(chan struct{}), writeDone: make(chan struct{}), connections: make(map[net.Conn]struct{})}
	next.transport = privateTransport(func(ctx context.Context, proto, dest string) (net.Conn, error) {
		if next.isRetired() {
			return nil, errors.New("OpenVPN generation retired")
		}
		conn, err := network.DialContext(ctx, proto, dest)
		if err != nil {
			return nil, err
		}
		return next.track(conn)
	})
	next.refresh = newRefreshTransport(next.transport)
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		dev.Close()
		return false
	}
	s.configured = next
	go next.injectPackets()
	go next.sendPackets(s)
	return true
}

func (s *openVPNPacketBridge) receive(packet []byte) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	generation := s.configured
	if !s.published || generation == nil || len(packet) < 20 || len(packet) > maxOpenVPNPacket ||
		(packet[0]>>4 != 4 && packet[0]>>4 != 6) || len(generation.inbound) == cap(generation.inbound) {
		return false
	}
	// This runs on the OpenVPN thread. Copy borrowed bytes and return immediately.
	select {
	case generation.inbound <- append([]byte(nil), packet...):
		s.rx.Add(int64(len(packet)))
		return true
	default:
		return false
	}
}

func (s *openVPNPacketBridge) event(event, generation uintptr) {
	s.mu.Lock()
	defer s.mu.Unlock()
	switch event {
	case openVPNConnected:
		if s.closed || s.configured == nil || generation <= s.lastConnected {
			return
		}
		s.tunnel.mu.Lock()
		if !s.tunnel.closed {
			s.tunnel.transport, s.tunnel.refreshTransport = s.configured.transport, s.configured.refresh
			s.published = true
			s.lastConnected = generation
			s.signalStartup("ready")
		}
		s.tunnel.mu.Unlock()
	case openVPNAuthRejected:
		s.withdraw()
		s.signalStartup("authentication_rejected")
	case openVPNFailed, openVPNStopped:
		s.withdraw()
		s.signalStartup("startup_failed")
	case openVPNDown:
		s.withdraw()
	}
}

func (s *openVPNPacketBridge) signalStartup(result string) {
	s.signalFirst.Do(func() { s.firstResult <- result })
}

func (s *openVPNPacketBridge) connected() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.published && !s.closed
}

// Called only with the owner mutex held. Closing sockets and joining pumps
// runs elsewhere so ABI callbacks can return without waiting for the Go stack.
func (s *openVPNPacketBridge) withdraw() {
	old := s.configured
	if old == nil {
		return
	}
	s.configured, s.published = nil, false
	s.tunnel.mu.Lock()
	if s.tunnel.transport == old.transport {
		s.tunnel.transport, s.tunnel.refreshTransport = nil, nil
	}
	s.tunnel.mu.Unlock()
	close(old.retired)
	s.retirements.Add(1)
	go func() { defer s.retirements.Done(); old.dispose() }()
}

func (s *openVPNPacketBridge) Close() error {
	s.once.Do(func() {
		s.mu.Lock()
		s.closed = true
		s.withdraw()
		s.mu.Unlock()
		s.backend.stop(s.handle)
		<-s.runDone
		s.retirements.Wait()
		s.backend.free(s.handle)
		openVPNSessions.Delete(s.owner)
	})
	return nil
}

type openVPNGeneration struct {
	device                       tun.Device
	transport, refresh           *http.Transport
	inbound                      chan []byte
	retired, readDone, writeDone chan struct{}
	connMu                       sync.Mutex
	connections                  map[net.Conn]struct{}
}

func (g *openVPNGeneration) isRetired() bool {
	select {
	case <-g.retired:
		return true
	default:
		return false
	}
}

func (g *openVPNGeneration) injectPackets() {
	defer close(g.writeDone)
	for {
		select {
		case <-g.retired:
			return
		case packet := <-g.inbound:
			if g.isRetired() {
				return
			}
			_, _ = g.device.Write([][]byte{packet}, 0)
		}
	}
}

func (g *openVPNGeneration) sendPackets(owner *openVPNPacketBridge) {
	defer close(g.readDone)
	packets, sizes := [][]byte{make([]byte, maxOpenVPNPacket)}, make([]int, 1)
	for {
		count, err := g.device.Read(packets, sizes, 0)
		if err != nil || count == 0 {
			return
		}
		// Even retired, keep draining unbuffered netstack notifications until
		// Close finishes. Retired generations can never submit outbound frames.
		owner.mu.Lock()
		if owner.configured == g && owner.published && !g.isRetired() {
			if owner.backend.send(owner.handle, packets[0][:sizes[0]]) {
				owner.tx.Add(int64(sizes[0]))
			}
		}
		owner.mu.Unlock()
	}
}

func (g *openVPNGeneration) dispose() {
	g.transport.CloseIdleConnections()
	g.refresh.CloseIdleConnections()
	g.connMu.Lock()
	for conn := range g.connections {
		conn.Close()
		delete(g.connections, conn)
	}
	g.connMu.Unlock()
	<-g.writeDone
	g.device.Close()
	<-g.readDone
}

func (g *openVPNGeneration) track(conn net.Conn) (net.Conn, error) {
	g.connMu.Lock()
	defer g.connMu.Unlock()
	if g.isRetired() {
		conn.Close()
		return nil, errors.New("OpenVPN generation retired")
	}
	g.connections[conn] = struct{}{}
	return &openVPNTrackedConn{Conn: conn, generation: g}, nil
}

type openVPNTrackedConn struct {
	net.Conn
	generation *openVPNGeneration
}

func (c *openVPNTrackedConn) Close() error {
	c.generation.connMu.Lock()
	delete(c.generation.connections, c.Conn)
	c.generation.connMu.Unlock()
	return c.Conn.Close()
}
