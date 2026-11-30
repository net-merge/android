package tun

import (
	"context"
	"net"
	"net/netip"
	"testing"

	M "github.com/xjasonlyu/tun2socks/v2/metadata"

	"netmerge-android/internal/engine"
	"netmerge-android/internal/nics"
)

// A device on a network's own subnet (a camera on a Wi-Fi without internet) is reached directly,
// even when the balancer has no usable network at all.
func TestLocalSubnetSkipsBalancing(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	go func() {
		if c, err := ln.Accept(); err == nil {
			c.Close()
		}
	}()
	port := uint16(ln.Addr().(*net.TCPAddr).Port)
	p := tunProxy{engine.NewBalancer(engine.NewScheduler(nil))}
	m := &M.Metadata{DstIP: netip.MustParseAddr("127.0.0.1"), DstPort: port}

	nics.SetLocal(nil)
	if _, err := p.DialContext(context.Background(), m); err == nil {
		t.Fatal("no networks and no local subnet: want an error")
	}
	// Lone addresses and link-local prefixes are ignored; the longest match wins.
	nics.SetLocal(map[int][]string{1: {"127.0.0.9/8"}, 2: {"127.0.0.1/32", "fe80::1/64"}, 3: {"127.0.0.2/24"}})
	if got := nics.Local(netip.MustParseAddr("127.0.0.1")); got != 3 {
		t.Fatalf("Local = %d, want 3", got)
	}
	if got := nics.Local(netip.MustParseAddr("8.8.8.8")); got != 0 {
		t.Fatalf("Local(8.8.8.8) = %d, want 0", got)
	}
	c, err := p.DialContext(context.Background(), m)
	if err != nil {
		t.Fatal(err)
	}
	c.Close()
	pc, err := p.DialUDP(m)
	if err != nil {
		t.Fatal(err)
	}
	pc.Close()
	nics.SetLocal(nil)
}
