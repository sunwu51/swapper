package w.util;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;

/**
 * Reads a standard ZIP inside a range of the agent file. Offsets in each central
 * directory are relative to that ZIP, including for the nested libraries.
 */
final class ZipIndex {
    private final RandomAccessFile file;
    private final long start;
    private final long end;

    ZipIndex(RandomAccessFile file) throws IOException {
        this(file, 0, file.length());
    }

    private ZipIndex(RandomAccessFile file, long start, long length) {
        this.file = file;
        this.start = start;
        this.end = start + length;
    }

    Map<String, Entry> entries(Predicate<String> include) throws IOException {
        ByteBuffer footer = findEndRecord();
        int count = unsignedShort(footer, ZipEntry.ENDTOT);
        int length = footer.getInt(ZipEntry.ENDSIZ);
        int offset = footer.getInt(ZipEntry.ENDOFF);
        if (count == 0xffff || length < 0 || offset < 0 || count != unsignedShort(footer, ZipEntry.ENDSUB)) {
            throw new ZipException("ZIP64, large and split archives are not supported");
        }
        long directoryStart = start + offset;
        ByteBuffer directory = read(directoryStart, length);
        Map<String, Entry> entries = new LinkedHashMap<>();
        int pos = 0;
        for (int i = 0; i < count; i++) {
            if (directory.limit() - pos < ZipEntry.CENHDR || directory.getInt(pos) != ZipEntry.CENSIG) {
                throw new ZipException("Invalid ZIP central directory header");
            }
            int nameLength = unsignedShort(directory, pos + ZipEntry.CENNAM);
            int recordLength = ZipEntry.CENHDR + nameLength + unsignedShort(directory, pos + ZipEntry.CENEXT)
                    + unsignedShort(directory, pos + ZipEntry.CENCOM);
            if (recordLength > directory.limit() - pos) {
                throw new ZipException("Truncated ZIP central directory entry");
            }
            String name = new String(directory.array(), pos + ZipEntry.CENHDR, nameLength, StandardCharsets.UTF_8);
            if (!name.endsWith("/") && include.test(name)) {
                entries.putIfAbsent(name, new Entry(directory, pos, directoryStart));
            }
            pos += recordLength;
        }
        return entries;
    }

    private ByteBuffer findEndRecord() throws IOException {
        // Usually there is no ZIP comment. Only scan further back if necessary.
        if (end - start < ZipEntry.ENDHDR) {
            throw new ZipException("Truncated ZIP archive");
        }
        ByteBuffer footer = read(end - ZipEntry.ENDHDR, ZipEntry.ENDHDR);
        if (footer.getInt(0) == ZipEntry.ENDSIG && unsignedShort(footer, ZipEntry.ENDCOM) == 0) {
            return footer;
        }
        int length = (int) Math.min(end - start, ZipEntry.ENDHDR + 0xffff);
        ByteBuffer tail = read(end - length, length);
        for (int i = length - ZipEntry.ENDHDR - 1; i >= 0; i--) {
            if (tail.getInt(i) == ZipEntry.ENDSIG
                    && i + ZipEntry.ENDHDR + unsignedShort(tail, i + ZipEntry.ENDCOM) == length) {
                return ByteBuffer.wrap(tail.array(), i, ZipEntry.ENDHDR).slice().order(ByteOrder.LITTLE_ENDIAN);
            }
        }
        throw new ZipException("Missing ZIP end of central directory");
    }

    private static int unsignedShort(ByteBuffer buffer, int offset) {
        return Short.toUnsignedInt(buffer.getShort(offset));
    }

    private ByteBuffer read(long position, int length) throws IOException {
        if (position < start || length > end - position) {
            throw new ZipException("Read outside ZIP bounds");
        }
        byte[] bytes = new byte[length];
        readFully(position, bytes, 0, length);
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    // Keep seek and read atomic. Unlike a shared FileChannel, this file stays
    // open if an application thread loading a resource is interrupted.
    private void readFully(long position, byte[] bytes, int off, int length) throws IOException {
        synchronized (file) {
            file.seek(position);
            file.readFully(bytes, off, length);
        }
    }

    final class Entry {
        private final long header;
        private final long limit;
        private final int method;
        private final int compressedSize;
        private final int crc;
        final int size;

        Entry(ByteBuffer directory, int pos, long limit) throws ZipException {
            this.header = start + directory.getInt(pos + ZipEntry.CENOFF);
            this.limit = limit;
            this.method = unsignedShort(directory, pos + ZipEntry.CENHOW);
            this.size = directory.getInt(pos + ZipEntry.CENLEN);
            this.compressedSize = directory.getInt(pos + ZipEntry.CENSIZ);
            this.crc = directory.getInt(pos + ZipEntry.CENCRC);
            if (header < start || header > limit - ZipEntry.LOCHDR || size < 0 || compressedSize < 0
                    || (method == ZipEntry.STORED && compressedSize != size)) {
                throw new ZipException("Invalid or unsupported ZIP entry size or offset");
            }
        }

        ZipIndex nestedJar(String name) throws IOException {
            if (method != ZipEntry.STORED) {
                throw new ZipException("Nested JAR " + name + " must be STORED for random access");
            }
            return new ZipIndex(file, dataOffset(), size);
        }

        private long dataOffset() throws IOException {
            // Extra fields can differ between the local and central headers.
            // Sizes come from the directory even if a data descriptor follows the entry.
            ByteBuffer local = read(header, ZipEntry.LOCHDR);
            if (local.getInt(0) != ZipEntry.LOCSIG || unsignedShort(local, ZipEntry.LOCHOW) != method) {
                throw new ZipException("Invalid ZIP local header");
            }
            long position = header + ZipEntry.LOCHDR + unsignedShort(local, ZipEntry.LOCNAM)
                    + unsignedShort(local, ZipEntry.LOCEXT);
            if (position > limit - compressedSize) {
                throw new ZipException("ZIP entry extends beyond its archive");
            }
            return position;
        }

        InputStream open() throws IOException {
            InputStream data = new RangeInputStream(dataOffset(), compressedSize);
            if (method == ZipEntry.STORED) {
                return data;
            }
            if (method != ZipEntry.DEFLATED) {
                throw new ZipException("Unsupported ZIP compression method " + method);
            }
            return new InflaterInputStream(data, new Inflater(true), 8192) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        inf.end();
                    }
                }
            };
        }

        byte[] readClass() throws IOException {
            try (DataInputStream input = new DataInputStream(open())) {
                byte[] bytes = new byte[size];
                input.readFully(bytes);
                CRC32 checksum = new CRC32();
                checksum.update(bytes);
                if (input.read() != -1 || (int) checksum.getValue() != crc) {
                    throw new ZipException("Invalid class size or CRC");
                }
                return bytes;
            }
        }
    }

    private final class RangeInputStream extends InputStream {
        private long position;
        private int remaining;
        private final byte[] single = new byte[1];

        RangeInputStream(long position, int remaining) {
            this.position = position;
            this.remaining = remaining;
        }

        @Override
        public int read() throws IOException {
            return read(single, 0, 1) < 0 ? -1 : single[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int off, int len) throws IOException {
            if (off < 0 || len < 0 || len > buffer.length - off) {
                throw new IndexOutOfBoundsException();
            }
            if (len == 0) {
                return 0;
            }
            if (remaining == 0) {
                return -1;
            }
            int count = Math.min(len, remaining);
            readFully(position, buffer, off, count);
            position += count;
            remaining -= count;
            return count;
        }

        @Override
        public int available() {
            return remaining;
        }
    }
}
