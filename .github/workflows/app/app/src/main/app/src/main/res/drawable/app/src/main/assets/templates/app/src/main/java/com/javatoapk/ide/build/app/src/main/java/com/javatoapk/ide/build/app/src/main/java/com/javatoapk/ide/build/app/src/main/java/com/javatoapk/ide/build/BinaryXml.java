package com.javatoapk.ide.build;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Düz metin AndroidManifest.xml dosyasını Android'in ikili XML (AXML) biçimine çevirir.
 * aapt2 kullanılmadığı için cihaz üzerinde, tamamen Java ile çalışır.
 * Yalnızca manifest için gereken özellikler desteklenir (kaynak referansı yok;
 * yalnızca çerçeve stilleri @android:style/... kullanılabilir).
 */
public final class BinaryXml {
    public static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private static final int CHUNK_XML = 0x0003;
    private static final int CHUNK_STRING_POOL = 0x0001;
    private static final int CHUNK_RESOURCE_MAP = 0x0180;
    private static final int CHUNK_START_NS = 0x0100;
    private static final int CHUNK_END_NS = 0x0101;
    private static final int CHUNK_START_TAG = 0x0102;
    private static final int CHUNK_END_TAG = 0x0103;

    private static final int TYPE_REFERENCE = 0x01;
    private static final int TYPE_STRING = 0x03;
    private static final int TYPE_INT_DEC = 0x10;
    private static final int TYPE_INT_HEX = 0x11;
    private static final int TYPE_INT_BOOLEAN = 0x12;

    /** android: ad alanındaki özniteliklerin kaynak kimlikleri (android.R.attr). */
    private static final Map<String, Integer> ATTR_IDS = new HashMap<>();
    private static final Map<String, Integer> STYLE_IDS = new HashMap<>();
    private static final Map<String, Integer> SCREEN_ORIENTATION = new HashMap<>();
    private static final Map<String, Integer> LAUNCH_MODE = new HashMap<>();
    private static final Map<String, Integer> CONFIG_CHANGES = new HashMap<>();
    private static final Map<String, Integer> SOFT_INPUT = new HashMap<>();
    private static final java.util.Set<String> BOOLEAN_ATTRS = new java.util.HashSet<>();
    private static final java.util.Set<String> INT_ATTRS = new java.util.HashSet<>();

    static {
        a("theme", 0x01010000); a("label", 0x01010001); a("icon", 0x01010002); a("name", 0x01010003);
        a("permission", 0x01010006); a("protectionLevel", 0x01010009); a("enabled", 0x0101000e);
        a("debuggable", 0x0101000f); a("exported", 0x01010010); a("process", 0x01010011);
        a("authorities", 0x01010018); a("grantUriPermissions", 0x0101001b); a("launchMode", 0x0101001d);
        a("screenOrientation", 0x0101001e); a("configChanges", 0x0101001f); a("description", 0x01010020);
        a("value", 0x01010024); a("resource", 0x01010025); a("mimeType", 0x01010026);
        a("scheme", 0x01010027); a("host", 0x01010028); a("port", 0x01010029);
        a("minSdkVersion", 0x0101020c); a("versionCode", 0x0101021b); a("versionName", 0x0101021c);
        a("windowSoftInputMode", 0x0101022b); a("targetSdkVersion", 0x01010270);
        a("maxSdkVersion", 0x01010271); a("allowBackup", 0x01010280); a("required", 0x0101028e);
        a("hardwareAccelerated", 0x010102d3); a("largeHeap", 0x0101035a); a("supportsRtl", 0x010103af);
        a("extractNativeLibs", 0x010104ea); a("usesCleartextTraffic", 0x010104ec);
        a("roundIcon", 0x0101052c);

        STYLE_IDS.put("Theme.DeviceDefault", 0x01030128);
        STYLE_IDS.put("Theme.DeviceDefault.NoActionBar", 0x01030129);
        STYLE_IDS.put("Theme.DeviceDefault.Light", 0x0103012b);
        STYLE_IDS.put("Theme.DeviceDefault.Light.NoActionBar", 0x0103012c);
        STYLE_IDS.put("Theme.Material", 0x01030224);
        STYLE_IDS.put("Theme.Material.NoActionBar", 0x0103022e);
        STYLE_IDS.put("Theme.Material.Light", 0x01030237);
        STYLE_IDS.put("Theme.Material.Light.NoActionBar", 0x01030241);
        STYLE_IDS.put("Theme.Holo.Light.NoActionBar", 0x010300f0);

        String[] bools = {"enabled", "debuggable", "exported", "grantUriPermissions", "allowBackup",
                "required", "hardwareAccelerated", "largeHeap", "supportsRtl", "extractNativeLibs",
                "usesCleartextTraffic"};
        for (String b : bools) BOOLEAN_ATTRS.add(b);
        String[] ints = {"versionCode", "minSdkVersion", "targetSdkVersion", "maxSdkVersion", "port"};
        for (String i : ints) INT_ATTRS.add(i);

        String[] orient = {"unspecified", "landscape", "portrait", "user", "behind", "sensor", "nosensor",
                "sensorLandscape", "sensorPortrait", "reverseLandscape", "reversePortrait", "fullSensor",
                "userLandscape", "userPortrait", "fullUser", "locked"};
        SCREEN_ORIENTATION.put("unspecified", -1);
        for (int i = 1; i < orient.length; i++) SCREEN_ORIENTATION.put(orient[i], i - 1);
        LAUNCH_MODE.put("standard", 0); LAUNCH_MODE.put("singleTop", 1);
        LAUNCH_MODE.put("singleTask", 2); LAUNCH_MODE.put("singleInstance", 3);
        LAUNCH_MODE.put("singleInstancePerTask", 4);

        CONFIG_CHANGES.put("mcc", 0x1); CONFIG_CHANGES.put("mnc", 0x2); CONFIG_CHANGES.put("locale", 0x4);
        CONFIG_CHANGES.put("touchscreen", 0x8); CONFIG_CHANGES.put("keyboard", 0x10);
        CONFIG_CHANGES.put("keyboardHidden", 0x20); CONFIG_CHANGES.put("navigation", 0x40);
        CONFIG_CHANGES.put("orientation", 0x80); CONFIG_CHANGES.put("screenLayout", 0x100);
        CONFIG_CHANGES.put("uiMode", 0x200); CONFIG_CHANGES.put("screenSize", 0x400);
        CONFIG_CHANGES.put("smallestScreenSize", 0x800); CONFIG_CHANGES.put("density", 0x1000);
        CONFIG_CHANGES.put("layoutDirection", 0x2000); CONFIG_CHANGES.put("colorMode", 0x4000);
        CONFIG_CHANGES.put("grammaticalGender", 0x8000); CONFIG_CHANGES.put("fontWeightAdjustment", 0x10000000);
        CONFIG_CHANGES.put("fontScale", 0x40000000);

        SOFT_INPUT.put("stateUnspecified", 0); SOFT_INPUT.put("stateUnchanged", 1);
        SOFT_INPUT.put("stateHidden", 2); SOFT_INPUT.put("stateAlwaysHidden", 3);
        SOFT_INPUT.put("stateVisible", 4); SOFT_INPUT.put("stateAlwaysVisible", 5);
        SOFT_INPUT.put("adjustUnspecified", 0); SOFT_INPUT.put("adjustResize", 0x10);
        SOFT_INPUT.put("adjustPan", 0x20); SOFT_INPUT.put("adjustNothing", 0x30);
    }

    private static void a(String name, int id) {
        ATTR_IDS.put(name, id);
    }

    private BinaryXml() {}

    // ---------------------------------------------------------------- model

    private static final class Attr {
        int nsIdx = -1;
        String name;
        int resId;
        int rawIdx = -1;
        int type;
        int data;
    }

    private static final class Node2 {
        String name;
        List<Attr> attrs = new ArrayList<>();
        List<Node2> children = new ArrayList<>();
    }

    private static final class Pool {
        final List<String> list = new ArrayList<>();
        final Map<String, Integer> index = new HashMap<>();

        int add(String s) {
            Integer i = index.get(s);
            if (i != null) return i;
            list.add(s);
            index.put(s, list.size() - 1);
            return list.size() - 1;
        }
    }

    // ---------------------------------------------------------------- public API

    /** @param warnings Atlanan öznitelikler için uyarı mesajları eklenir (null olabilir). */
    public static byte[] encode(String xml, List<String> warnings) throws Exception {
        if (warnings == null) warnings = new ArrayList<>();
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        try {
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Exception ignored) {
            // Android'in ayrıştırıcısı bu özelliği tanımayabilir.
        }
        f.setExpandEntityReferences(false);
        Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        Element root = doc.getDocumentElement();

        // 1) Önce kaynak kimlikli öznitelik adlarını topla (dizgi havuzunun başına, kimliğe göre sıralı gelmeli).
        TreeMap<Integer, String> idNames = new TreeMap<>();
        collectIdNames(root, idNames);
        Pool pool = new Pool();
        List<Integer> resMap = new ArrayList<>();
        for (Map.Entry<Integer, String> e : idNames.entrySet()) {
            pool.add(e.getValue());
            resMap.add(e.getKey());
        }
        int androidUri = pool.add(ANDROID_NS);
        int androidPrefix = pool.add("android");

        Node2 tree = build(root, pool, warnings);

        // 2) Parçaları yaz.
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeNs(body, CHUNK_START_NS, androidPrefix, androidUri);
        writeElement(body, tree, pool);
        writeNs(body, CHUNK_END_NS, androidPrefix, androidUri);

        byte[] poolBytes = stringPool(pool.list);
        ByteArrayOutputStream resBytes = new ByteArrayOutputStream();
        if (!resMap.isEmpty()) {
            w16(resBytes, CHUNK_RESOURCE_MAP);
            w16(resBytes, 8);
            w32(resBytes, 8 + 4 * resMap.size());
            for (int id : resMap) w32(resBytes, id);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        w16(out, CHUNK_XML);
        w16(out, 8);
        w32(out, 8 + poolBytes.length + resBytes.size() + body.size());
        out.write(poolBytes, 0, poolBytes.length);
        out.write(resBytes.toByteArray(), 0, resBytes.size());
        out.write(body.toByteArray(), 0, body.size());
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- tree building

    private static void collectIdNames(Element e, TreeMap<Integer, String> out) {
        NamedNodeMap attrs = e.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            if (ANDROID_NS.equals(a.getNamespaceURI())) {
                Integer id = ATTR_IDS.get(a.getLocalName());
                if (id != null) out.put(id, a.getLocalName());
            }
        }
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element) collectIdNames((Element) c, out);
        }
    }

    private static Node2 build(Element e, Pool pool, List<String> warnings) {
        Node2 n = new Node2();
        n.name = e.getLocalName() != null ? e.getLocalName() : e.getTagName();
        pool.add(n.name);
        NamedNodeMap attrs = e.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            String qname = a.getNodeName();
            if (qname.equals("xmlns") || qname.startsWith("xmlns:")) continue;
            String ns = a.getNamespaceURI();
            String local = a.getLocalName() != null ? a.getLocalName() : qname;
            String value = a.getNodeValue();
            Attr at = new Attr();
            at.name = local;
            if (ns == null) {
                at.nsIdx = -1;
                at.resId = 0;
                at.type = TYPE_STRING;
                at.rawIdx = pool.add(value);
                at.data = at.rawIdx;
                pool.add(local);
            } else if (ANDROID_NS.equals(ns)) {
                at.nsIdx = pool.add(ANDROID_NS);
                Integer id = ATTR_IDS.get(local);
                at.resId = id == null ? 0 : id;
                pool.add(local);
                if (!typeValue(at, local, value, pool, warnings)) continue;
            } else {
                warnings.add("'" + qname + "' özniteliği (ad alanı desteklenmiyor) atlandı.");
                continue;
            }
            n.attrs.add(at);
        }
        Collections.sort(n.attrs, new Comparator<Attr>() {
            @Override
            public int compare(Attr x, Attr y) {
                boolean xi = x.resId != 0, yi = y.resId != 0;
                if (xi != yi) return xi ? -1 : 1;
                return xi ? Integer.compare(x.resId, y.resId) : 0;
            }
        });
        for (Node c = e.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element) n.children.add(build((Element) c, pool, warnings));
        }
        return n;
    }

    private static boolean typeValue(Attr at, String local, String v, Pool pool, List<String> warnings) {
        String s = v.trim();
        if (s.startsWith("@")) {
            String ref = s.substring(1);
            if (ref.startsWith("android:style/")) {
                Integer id = STYLE_IDS.get(ref.substring("android:style/".length()));
                if (id != null) {
                    at.type = TYPE_REFERENCE;
                    at.data = id;
                    at.rawIdx = -1;
                    return true;
                }
            }
            warnings.add("android:" + local + "=\"" + v + "\" atlandı: cihaz içi derlemede kaynak (res/) desteklenmez.");
            return false;
        }
        if (BOOLEAN_ATTRS.contains(local) && (s.equals("true") || s.equals("false"))) {
            at.type = TYPE_INT_BOOLEAN;
            at.data = s.equals("true") ? 0xFFFFFFFF : 0;
            at.rawIdx = -1;
            return true;
        }
        if (INT_ATTRS.contains(local)) {
            try {
                at.type = TYPE_INT_DEC;
                at.data = Integer.parseInt(s);
                at.rawIdx = -1;
                return true;
            } catch (NumberFormatException ignored) {
                // sayı değilse dizgi olarak yaz (ör. minSdkVersion="Q")
            }
        }
        Map<String, Integer> table = null;
        boolean flags = false;
        if (local.equals("screenOrientation")) table = SCREEN_ORIENTATION;
        else if (local.equals("launchMode")) table = LAUNCH_MODE;
        else if (local.equals("configChanges")) { table = CONFIG_CHANGES; flags = true; }
        else if (local.equals("windowSoftInputMode")) { table = SOFT_INPUT; flags = true; }
        if (table != null) {
            int result = 0;
            boolean ok = true;
            for (String part : flags ? s.split("\\|") : new String[]{s}) {
                Integer val = table.get(part.trim());
                if (val == null) { ok = false; break; }
                result |= val;
            }
            if (!ok) {
                warnings.add("android:" + local + "=\"" + v + "\" tanınmadı, atlandı.");
                return false;
            }
            at.type = TYPE_INT_HEX;
            at.data = result;
            at.rawIdx = -1;
            return true;
        }
        at.type = TYPE_STRING;
        at.rawIdx = pool.add(v);
        at.data = at.rawIdx;
        return true;
    }

    // ---------------------------------------------------------------- chunk writers

    private static void writeNs(ByteArrayOutputStream o, int type, int prefix, int uri) {
        w16(o, type);
        w16(o, 16);
        w32(o, 24);
        w32(o, 1);
        w32(o, -1);
        w32(o, prefix);
        w32(o, uri);
    }

    private static void writeElement(ByteArrayOutputStream o, Node2 n, Pool pool) {
        // Havuz bu noktada tamamlandı; adlar build() sırasında eklendi.
        int nameIdx = pool.index.get(n.name);
        int size = 36 + 20 * n.attrs.size();
        w16(o, CHUNK_START_TAG);
        w16(o, 16);
        w32(o, size);
        w32(o, 1);
        w32(o, -1);
        w32(o, -1);          // ad alanı yok
        w32(o, nameIdx);
        w16(o, 20);          // attributeStart
        w16(o, 20);          // attributeSize
        w16(o, n.attrs.size());
        w16(o, 0);
        w16(o, 0);
        w16(o, 0);
        for (Attr a : n.attrs) {
            w32(o, a.nsIdx);
            w32(o, pool.index.get(a.name));
            w32(o, a.rawIdx);
            w16(o, 8);
            o.write(0);
            o.write(a.type);
            w32(o, a.data);
        }
        for (Node2 c : n.children) writeElement(o, c, pool);
        w16(o, CHUNK_END_TAG);
        w16(o, 16);
        w32(o, 24);
        w32(o, 1);
        w32(o, -1);
        w32(o, -1);
        w32(o, nameIdx);
    }

    private static byte[] stringPool(List<String> strings) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int[] offsets = new int[strings.size()];
        for (int i = 0; i < strings.size(); i++) {
            offsets[i] = data.size();
            String s = strings.get(i);
            int len = s.length();
            if (len > 0x7FFF) {
                w16(data, 0x8000 | (len >>> 16));
                w16(data, len & 0xFFFF);
            } else {
                w16(data, len);
            }
            for (int k = 0; k < len; k++) w16(data, s.charAt(k));
            w16(data, 0);
        }
        while (data.size() % 4 != 0) data.write(0);
        int headerSize = 28;
        int stringsStart = headerSize + 4 * strings.size();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        w16(o, CHUNK_STRING_POOL);
        w16(o, headerSize);
        w32(o, stringsStart + data.size());
        w32(o, strings.size());
        w32(o, 0);
        w32(o, 0);           // UTF-16
        w32(o, stringsStart);
        w32(o, 0);
        for (int off : offsets) w32(o, off);
        byte[] d = data.toByteArray();
        o.write(d, 0, d.length);
        return o.toByteArray();
    }

    private static void w16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    private static void w32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
        o.write((v >>> 16) & 0xFF);
        o.write((v >>> 24) & 0xFF);
    }
          }
      
