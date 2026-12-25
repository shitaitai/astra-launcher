package com.local.waylith.port;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** 极简 protobuf 读写（无依赖，安卓可用）。只覆盖 CM 协议用到的 wire 类型。 */
final class WsProto {

    static final class W {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        W varint(long v) {
            while ((v & ~0x7FL) != 0) {
                out.write((int) ((v & 0x7F) | 0x80));
                v >>>= 7;
            }
            out.write((int) (v & 0x7F));
            return this;
        }

        W tag(int field, int wire) {
            return varint(((long) field << 3) | wire);
        }

        W u32(int field, long v) {
            if (v == 0L) return this;
            tag(field, 0);
            return varint(v);
        }

        W u64(int field, long v) {
            return u32(field, v);
        }

        W i32(int field, int v) {
            if (v == 0) return this;
            tag(field, 0);
            return varint(v & 0xFFFFFFFFL);
        }

        W bool(int field, boolean v) {
            return v ? u32(field, 1) : this;
        }

        W fixed64(int field, long v) {
            tag(field, 1);
            for (int i = 0; i < 8; i++) out.write((int) ((v >>> (8 * i)) & 0xFF));
            return this;
        }

        W fixed32(int field, int v) {
            tag(field, 5);
            for (int i = 0; i < 4; i++) out.write((v >>> (8 * i)) & 0xFF);
            return this;
        }

        W bytes(int field, byte[] b) {
            tag(field, 2);
            varint(b.length);
            out.write(b, 0, b.length);
            return this;
        }

        W str(int field, String s) {
            return bytes(field, s.getBytes(StandardCharsets.UTF_8));
        }

        W msg(int field, W sub) {
            return bytes(field, sub.toByteArray());
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }
    }

    static final class R {
        private final byte[] buf;
        private int pos;
        private final int end;
        private int field;
        private int wire;

        R(byte[] b) {
            this(b, 0, b.length);
        }

        R(byte[] b, int off, int len) {
            this.buf = b;
            this.pos = off;
            this.end = off + len;
        }

        boolean next() {
            if (pos >= end) return false;
            long key = readVarint();
            field = (int) (key >>> 3);
            wire = (int) (key & 7);
            return field > 0;
        }

        int field() {
            return field;
        }

        int wire() {
            return wire;
        }

        long varint() {
            return readVarint();
        }

        int int32() {
            return (int) readVarint();
        }

        long fixed64() {
            long v = 0;
            for (int i = 0; i < 8; i++) v |= ((long) (buf[pos++] & 0xFF)) << (8 * i);
            return v;
        }

        int fixed32() {
            int v = 0;
            for (int i = 0; i < 4; i++) v |= (buf[pos++] & 0xFF) << (8 * i);
            return v;
        }

        byte[] bytes() {
            int n = (int) readVarint();
            if (n < 0 || pos + n > end) throw new IllegalStateException("bad length " + n);
            byte[] r = new byte[n];
            System.arraycopy(buf, pos, r, 0, n);
            pos += n;
            return r;
        }

        String str() {
            return new String(bytes(), StandardCharsets.UTF_8);
        }

        void skip() {
            switch (wire) {
                case 0: readVarint(); break;
                case 1: pos += 8; break;
                case 2: { int n = (int) readVarint(); pos += n; break; }
                case 5: pos += 4; break;
                default: throw new IllegalStateException("bad wire " + wire);
            }
        }

        private long readVarint() {
            long r = 0;
            int s = 0;
            while (true) {
                if (pos >= end) throw new IllegalStateException("varint eof");
                int b = buf[pos++] & 0xFF;
                r |= ((long) (b & 0x7F)) << s;
                if ((b & 0x80) == 0) return r;
                s += 7;
                if (s > 63) throw new IllegalStateException("varint too long");
            }
        }
    }
}
