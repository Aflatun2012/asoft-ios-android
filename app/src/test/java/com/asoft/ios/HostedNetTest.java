package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

/** HostedNet: the wifi-dns= setting for xnuhost's wifi=user, from the phone's nameservers. */
public class HostedNetTest {
    @Test
    public void theNameserversKeepAndroidsOrder() {
        assertEquals("wifi-dns=192.168.1.1", HostedNet.dnsSet(Collections.singletonList("192.168.1.1")));
        assertEquals("wifi-dns=192.168.1.1,8.8.8.8,9.9.9.9", HostedNet.dnsSet(Arrays.asList("192.168.1.1", "8.8.8.8", "9.9.9.9")));
        assertEquals("wifi-dns=10.0.0.2,1.1.1.1", HostedNet.dnsSet(Arrays.asList("10.0.0.2", "1.1.1.1")));
    }

    @Test
    public void atMostThreeAreGivenAndRepeatsAreLeftOut() {
        assertEquals("wifi-dns=1.1.1.1,2.2.2.2,3.3.3.3", HostedNet.dnsSet(Arrays.asList("1.1.1.1", "1.1.1.1", "2.2.2.2", "3.3.3.3", "4.4.4.4")));
    }

    @Test
    public void whatXnuhostRefusesOrCannotReachIsLeftOut() {
        // IPv6 (an IPv6-only network's resolvers), the zero address, the phone's own loopback (the guest has no door to it), text that is not an address
        assertEquals("wifi-dns=8.8.8.8", HostedNet.dnsSet(Arrays.asList("2001:4860:4860::8888", "0.0.0.0", "127.0.0.1", "127.0.0.53", "fe80::1%wlan0",
                "dns.google", "", "256.1.1.1", "1.1.1", "01.1.1.1x", "8.8.8.8")));
        assertEquals("wifi-dns=172.16.0.1", HostedNet.dnsSet(Arrays.asList(null, "172.16.0.1")));
    }

    @Test
    public void theStartNoteSaysWhichNameserversTheGuestGetsOrThatItHasNone() {
        String with = HostedNet.startNote(Arrays.asList("render=fast", "wifi-dns=192.168.1.1,8.8.8.8"));
        org.junit.Assert.assertTrue(with, with.contains("forwarded to 192.168.1.1, 8.8.8.8"));
        // offline (or IPv6 only): no wifi-dns= was made, and the note says what that means for the guest
        String none = HostedNet.startNote(Collections.singletonList("render=fast"));
        org.junit.Assert.assertTrue(none, none.contains("no usable IPv4 nameserver") && none.contains("8.8.8.8 and 1.1.1.1") && none.contains("internet"));
        org.junit.Assert.assertTrue(HostedNet.startNote(Collections.<String>emptyList()).contains("no usable IPv4 nameserver"));
    }

    @Test
    public void noUsableServerLeavesXnuhostItsDefaults() {
        assertNull(HostedNet.dnsSet(null));
        assertNull(HostedNet.dnsSet(Collections.<String>emptyList()));
        assertNull(HostedNet.dnsSet(Arrays.asList("2001:db8::1", "0.0.0.0", "127.0.0.1")));
    }

    @Test
    public void theResolvConfIsOneNameserverALineWithXnuhostsDefaultsWhenNoneIsUsable() {
        // what HostedOverlay writes when the phone's network changes (libslirp uses the first line)
        assertEquals("nameserver 192.168.1.1\nnameserver 8.8.8.8\n", HostedNet.resolvConf(Arrays.asList("192.168.1.1", "8.8.8.8")));
        assertEquals("nameserver 10.0.0.2\n", HostedNet.resolvConf(Arrays.asList("fe80::1", "10.0.0.2", "10.0.0.2")));
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", HostedNet.resolvConf(Collections.<String>emptyList()));
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", HostedNet.resolvConf(Arrays.asList("2001:db8::1", "127.0.0.1", "0.0.0.0")));
        assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", HostedNet.resolvConf(null));
        // the same filter as the command line's
        assertEquals(Arrays.asList("1.1.1.1", "2.2.2.2", "3.3.3.3"), HostedNet.usable(Arrays.asList("1.1.1.1", "2.2.2.2", "3.3.3.3", "4.4.4.4")));
    }

    @Test
    public void theSettingIsOneOfXnuhostsOwnKeys() {
        // what HostedRun.command accepts as a --set value: lower case key, no space
        String s = HostedNet.dnsSet(Arrays.asList("192.168.1.1", "8.8.8.8"));
        assertEquals(true, s.matches("[a-z][a-z0-9-]*=[^\\s\\u0000]+"));
    }
}
