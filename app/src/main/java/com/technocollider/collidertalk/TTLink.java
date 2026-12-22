package com.technocollider.collidertalk;

import android.net.Uri;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Parses TeamTalk links: tt://host:port[/channel] or teamtalk://... */
public class TTLink {

    public static ServerStore.ServerEntry parse(String raw) {
        String link = raw.trim();
        String lower = link.toLowerCase(Locale.ROOT);
        String rest;
        if (lower.startsWith("tt://")) {
            rest = link.substring(5);
        } else if (lower.startsWith("teamtalk://")) {
            rest = link.substring(11);
        } else {
            throw new IllegalArgumentException("Not a TeamTalk link (expected tt:// or teamtalk://)");
        }

        String base = rest;
        String query = "";
        int q = rest.indexOf('?');
        if (q >= 0) {
            base = rest.substring(0, q);
            query = rest.substring(q + 1);
        }

        Map<String, String> qparams = new HashMap<>();
        if (!query.isEmpty()) {
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    String k = Uri.decode(pair.substring(0, eq)).toLowerCase(Locale.ROOT);
                    String v = Uri.decode(pair.substring(eq + 1));
                    qparams.put(k, v);
                }
            }
        }

        String username = "";
        String password = "";
        if (base.contains("@")) {
            int at = base.indexOf('@');
            String userinfo = base.substring(0, at);
            base = base.substring(at + 1);
            int colon = userinfo.indexOf(':');
            if (colon >= 0) {
                username = Uri.decode(userinfo.substring(0, colon));
                password = Uri.decode(userinfo.substring(colon + 1));
            } else {
                username = Uri.decode(userinfo);
            }
        }
        if (qparams.containsKey("username")) {
            username = qparams.get("username");
        }
        if (qparams.containsKey("password")) {
            password = qparams.get("password");
        }

        String hostpart = base;
        String channel = "";
        int slash = base.indexOf('/');
        if (slash >= 0) {
            hostpart = base.substring(0, slash);
            channel = base.substring(slash + 1);
            if (channel.startsWith("$")) {
                channel = channel.substring(1);
            }
            if (!channel.isEmpty() && !channel.startsWith("/")) {
                channel = "/" + channel;
            }
        }

        String host = hostpart;
        int tcpPort = 10333;
        int udpPort = 10333;
        boolean encrypted = false;
        int colon = hostpart.lastIndexOf(':');
        if (colon >= 0) {
            host = hostpart.substring(0, colon);
            String portpart = hostpart.substring(colon + 1);
            if (portpart.toLowerCase(Locale.ROOT).endsWith("s")) {
                encrypted = true;
                portpart = portpart.substring(0, portpart.length() - 1);
            }
            try {
                tcpPort = Integer.parseInt(portpart);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid port in link");
            }
            udpPort = tcpPort;
        } else if (hostpart.toLowerCase(Locale.ROOT).endsWith("s")) {
            encrypted = true;
            host = hostpart.substring(0, hostpart.length() - 1);
        }

        if (qparams.containsKey("tcpport")) {
            try {
                tcpPort = Integer.parseInt(qparams.get("tcpport"));
            } catch (NumberFormatException ignored) {
            }
        }
        if (qparams.containsKey("udpport")) {
            try {
                udpPort = Integer.parseInt(qparams.get("udpport"));
            } catch (NumberFormatException ignored) {
            }
        }
        if (qparams.containsKey("encrypted")) {
            String v = qparams.get("encrypted").toLowerCase(Locale.ROOT);
            encrypted = v.equals("1") || v.equals("true") || v.equals("yes");
        }
        if (qparams.containsKey("channel")) {
            String ch = qparams.get("channel");
            if (!ch.startsWith("/")) {
                ch = "/" + ch;
            }
            channel = ch;
        }

        if (host.isEmpty()) {
            throw new IllegalArgumentException("Missing host in link");
        }

        ServerStore.ServerEntry e = new ServerStore.ServerEntry();
        e.name = host;
        e.host = host;
        e.tcpPort = tcpPort;
        e.udpPort = udpPort;
        e.username = username;
        e.password = password;
        e.channel = channel;
        e.encrypted = encrypted;
        return e;
    }
}
