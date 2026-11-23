package com.asoft.ios;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The hosted XNU mode's network (iOS 27 without root): xnuhost's wifi=user gives the guest a Wi-Fi network of its own
 * making with user-mode NAT behind it (libslirp: the guest's TCP, UDP and DNS leave through this app's own sockets), and
 * libslirp forwards the guest's DNS to the host's first nameserver. The host's are what the phone's current network says
 * (ConnectivityManager), passed as wifi-dns= on xnuhost's command line; none usable (an IPv6-only network, no network
 * yet) leaves xnuhost its defaults (8.8.8.8, 1.1.1.1). The format is pure and unit-tested (HostedNetTest).
 */
final class HostedNet {
    private HostedNet() {}

    /** libslirp uses the first nameserver of the file xnuhost writes; the rest are kept for when it learns to use them. */
    static final int MAX_DNS = 3;

    private static final Pattern QUAD =
            Pattern.compile("(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");

    /**
     * The wifi-dns= setting for @servers (their text, as InetAddress.getHostAddress gives it), or null when none is usable.
     * The order is kept; what xnuhost refuses or cannot reach is left out: not a dotted quad (IPv6 included), 0.0.0.0, a
     * loopback address (the guest has no door to the phone's own loopback), a repeat; at most MAX_DNS.
     */
    static String dnsSet(List<String> servers) {
        List<String> use = usable(servers);
        return use.isEmpty() ? null : "wifi-dns=" + String.join(",", use);
    }

    /** The servers dnsSet would give, in order. */
    static List<String> usable(List<String> servers) {
        List<String> use = new ArrayList<>();
        if (servers != null) {
            for (String s : servers) {
                if (s == null || !QUAD.matcher(s).matches() || s.equals("0.0.0.0") || s.startsWith("127.") || use.contains(s)) {
                    continue;
                }
                use.add(s);
                if (use.size() == MAX_DNS) {
                    break;
                }
            }
        }
        return use;
    }

    /** What xnuhost uses when it is given none (the tap path's defaults). */
    static final List<String> DEFAULT_DNS = java.util.Arrays.asList("8.8.8.8", "1.1.1.1");

    /**
     * The text of session/resolv.conf for @servers, as libslirp reads it ("nameserver A" a line): the usable ones, else xnuhost's
     * defaults. HostedOverlay rewrites the file with it when the phone's network changes (libslirp looks at the file again
     * whenever it changes, and uses its first server).
     */
    static String resolvConf(List<String> servers) {
        List<String> use = usable(servers);
        StringBuilder b = new StringBuilder();
        for (String s : use.isEmpty() ? DEFAULT_DNS : use) {
            b.append("nameserver ").append(s).append('\n');
        }
        return b.toString();
    }

    /** The IPv4 nameservers of @lp, in Android's order. */
    static List<String> dnsServers(LinkProperties lp) {
        List<String> out = new ArrayList<>();
        if (lp != null) {
            for (InetAddress a : lp.getDnsServers()) {
                if (a instanceof Inet4Address) {
                    out.add(a.getHostAddress());
                }
            }
        }
        return out;
    }

    /** The IPv4 nameservers of the phone's current network, in Android's order; empty when there is no network or none is IPv4. */
    static List<String> dnsServers(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm == null ? null : cm.getActiveNetwork();
            return dnsServers(n == null ? null : cm.getLinkProperties(n));
        } catch (RuntimeException e) {
            // no network service: xnuhost's own defaults
            return new ArrayList<>();
        }
    }

    /** The settings this adds to xnuhost's command line (HostedRun.command's extraSets): wifi-dns=, or nothing. */
    static List<String> sets(Context c) {
        List<String> sets = new ArrayList<>();
        String dns = dnsSet(dnsServers(c));
        if (dns != null) {
            sets.add(dns);
        }
        return sets;
    }

    /**
     * What the log says at a start about the guest's DNS: the nameservers it forwards to, or, with none usable (@sets has no wifi-dns=:
     * the phone is offline, or its default network has only IPv6 ones), that xnuhost falls back to 8.8.8.8 and 1.1.1.1 and those answer only
     * if the phone reaches the internet. On the S25 on 2026-11-23 the phone was offline for every K2 run, nothing the guest asked ever
     * resolved, and the log did not say so.
     */
    static String startNote(List<String> sets) {
        for (String s : sets) {
            if (s.startsWith("wifi-dns=")) {
                return "network: the guest's DNS is forwarded to " + s.substring("wifi-dns=".length()).replace(",", ", ")
                        + " (the phone's default network's nameservers)";
            }
        }
        return "network: no usable IPv4 nameserver on the phone's default network (offline, or IPv6 only): the guest's DNS goes to 8.8.8.8 and 1.1.1.1 and"
                + " is answered only if the phone has internet; without it nothing the guest asks resolves, iOS's captive check times out and it will"
                + " not rejoin its known open network by itself";
    }
}
