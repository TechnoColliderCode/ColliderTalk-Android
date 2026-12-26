package com.technocollider.collidertalk;

import android.content.Context;
import android.net.Uri;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Imports a TeamTalk .tt server list file. The TeamTalk Android app saves this
 * file to Downloads when the user taps Export server list.
 */
public class TtFileImporter {

    public static class Result {
        public int added = 0;
        public int updated = 0;
        public String error = "";
    }

    public static Result importUri(Context ctx, Uri uri, ServerStore store) {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                Result r = new Result();
                r.error = "Could not open the file.";
                return r;
            }
            return importStream(in, store);
        } catch (Exception e) {
            Result r = new Result();
            r.error = "Could not open the file: " + e.getMessage();
            return r;
        }
    }

    public static Result importStream(InputStream in, ServerStore store) {
        Result r = new Result();
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            DocumentBuilder b = f.newDocumentBuilder();
            Document doc = b.parse(in);
            Element root = doc.getDocumentElement();
            if (root == null || !"teamtalk".equalsIgnoreCase(root.getTagName())) {
                r.error = "This is not a TeamTalk server list file.";
                return r;
            }
            List<ServerStore.ServerEntry> list = store.load();
            NodeList hosts = root.getElementsByTagName("host");
            for (int i = 0; i < hosts.getLength(); i++) {
                Node n = hosts.item(i);
                if (!(n instanceof Element)) {
                    continue;
                }
                Element h = (Element) n;
                String name = childText(h, "name");
                String host = childText(h, "address");
                if (host.isEmpty()) {
                    continue;
                }
                int tcp = parseInt(childText(h, "tcpport"), 10333);
                int udp = parseInt(childText(h, "udpport"), tcp);
                boolean encrypted = "true".equalsIgnoreCase(childText(h, "encrypted"));
                Element auth = firstChild(h, "auth");
                String username = auth == null ? "" : childText(auth, "username");
                String password = auth == null ? "" : childText(auth, "password");
                String nickname = auth == null ? "" : childText(auth, "nickname");
                Element join = firstChild(h, "join");
                String channel = join == null ? "" : childText(join, "channel");

                ServerStore.ServerEntry match = null;
                for (ServerStore.ServerEntry e : list) {
                    if (e.host.equalsIgnoreCase(host) && e.tcpPort == tcp
                            && e.username.equalsIgnoreCase(username)) {
                        match = e;
                        break;
                    }
                }
                if (match != null) {
                    if (!name.isEmpty()) {
                        match.name = name;
                    }
                    match.udpPort = udp;
                    match.password = password;
                    if (!channel.isEmpty()) {
                        match.channel = channel;
                    }
                    if (!nickname.isEmpty()) {
                        match.nickname = nickname;
                    }
                    match.encrypted = encrypted;
                    r.updated++;
                } else {
                    ServerStore.ServerEntry e = new ServerStore.ServerEntry();
                    e.id = UUID.randomUUID().toString();
                    e.name = name.isEmpty() ? host : name;
                    e.host = host;
                    e.tcpPort = tcp;
                    e.udpPort = udp;
                    e.username = username;
                    e.password = password;
                    e.channel = channel;
                    e.nickname = nickname;
                    e.encrypted = encrypted;
                    list.add(e);
                    r.added++;
                }
            }
            store.save(list);
            if (r.added == 0 && r.updated == 0) {
                r.error = "No servers found in this file.";
            }
        } catch (Exception e) {
            r.error = "Could not read the file: " + e.getMessage();
        }
        return r;
    }

    private static Element firstChild(Element parent, String tag) {
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element && tag.equalsIgnoreCase(n.getNodeName())) {
                return (Element) n;
            }
        }
        return null;
    }

    private static String childText(Element parent, String tag) {
        Element c = firstChild(parent, tag);
        if (c == null) {
            return "";
        }
        String t = c.getTextContent();
        return t == null ? "" : t.trim();
    }

    private static int parseInt(String s, int dflt) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return dflt;
        }
    }
}
