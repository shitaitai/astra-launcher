package com.local.waylith.port;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Depot manifest 解析：四段 magic 容器 + ContentManifestPayload/Metadata。 */
final class WsManifest {

    static final int MAGIC_PAYLOAD = 0x71F617D0;
    static final int MAGIC_METADATA = 0x1F4812BE;
    static final int MAGIC_SIGNATURE = 0x1B81B817;
    static final int MAGIC_END = 0x32C415AB;

    static final class Chunk {
        byte[] sha;
        int crc;
        long offset;
        int cbOriginal;
        int cbCompressed;

        String shaHex() {
            StringBuilder sb = new StringBuilder();
            for (byte b : sha) sb.append(String.format("%02x", b));
            return sb.toString();
        }
    }

    static final class Entry {
        String name;
        long size;
        int flags;
        String linkTarget;
        final List<Chunk> chunks = new ArrayList<>();
    }

    static final class Manifest {
        int depotId;
        long gidManifest;
        boolean filenamesEncrypted;
        long cbDiskOriginal;
        final List<Entry> files = new ArrayList<>();
    }

    static Manifest parse(byte[] blob) throws IOException {
        Manifest m = new Manifest();
        int pos = 0;
        byte[] payload = null, meta = null;
        while (pos + 8 <= blob.length) {
            int magic = WsCm.le32(blob, pos);
            int len = WsCm.le32(blob, pos + 4);
            pos += 8;
            if (len < 0 || pos + len > blob.length) break;
            if (magic == MAGIC_PAYLOAD) {
                payload = new byte[len];
                System.arraycopy(blob, pos, payload, 0, len);
            } else if (magic == MAGIC_METADATA) {
                meta = new byte[len];
                System.arraycopy(blob, pos, meta, 0, len);
            } else if (magic == MAGIC_END) {
                break;
            }
            pos += len;
        }
        if (payload == null) throw new IOException("manifest 缺少 payload 段");
        if (meta != null) {
            WsProto.R mr = new WsProto.R(meta);
            while (mr.next()) {
                switch (mr.field()) {
                    case 1: m.depotId = mr.int32(); break;
                    case 2: m.gidManifest = mr.varint(); break;
                    case 4: m.filenamesEncrypted = mr.varint() != 0; break;
                    case 5: m.cbDiskOriginal = mr.varint(); break;
                    default: mr.skip();
                }
            }
        }
        WsProto.R p = new WsProto.R(payload);
        while (p.next()) {
            if (p.field() != 1) {
                p.skip();
                continue;
            }
            byte[] mapping = p.bytes();
            Entry fe = new Entry();
            WsProto.R mr = new WsProto.R(mapping);
            while (mr.next()) {
                switch (mr.field()) {
                    case 1: fe.name = mr.str(); break;
                    case 2: fe.size = mr.varint(); break;
                    case 3: fe.flags = mr.wire() == 5 ? mr.fixed32() : mr.int32(); break;
                    case 6: {
                        byte[] cb = mr.bytes();
                        Chunk ch = new Chunk();
                        WsProto.R cr = new WsProto.R(cb);
                        while (cr.next()) {
                            switch (cr.field()) {
                                case 1: ch.sha = cr.bytes(); break;
                                case 2: ch.crc = cr.fixed32(); break;
                                case 3: ch.offset = cr.varint(); break;
                                case 4: ch.cbOriginal = cr.int32(); break;
                                case 5: ch.cbCompressed = cr.int32(); break;
                                default: cr.skip();
                            }
                        }
                        fe.chunks.add(ch);
                        break;
                    }
                    case 7: fe.linkTarget = mr.str(); break;
                    default: mr.skip();
                }
            }
            if (fe.name != null) m.files.add(fe);
        }
        return m;
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
