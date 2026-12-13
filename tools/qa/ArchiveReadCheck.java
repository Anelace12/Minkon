import android.system.Os;
import android.system.OsConstants;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import mihon.core.common.archive.ArchiveInputStream;
import mihon.core.common.archive.RandomAccessSource;

/** Runs against the debug APK's real libarchive in an isolated Android emulator. */
public final class ArchiveReadCheck {
    private static int failures;

    private static void verify(String mode, ArchiveInputStream input) throws Exception {
        try (ArchiveInputStream stream = input) {
            if (stream.getNextEntry() == null) throw new AssertionError("Missing fixture");
            byte[] dst = new byte[8];
            Arrays.fill(dst, (byte) 99);
            int zero = stream.read(dst, 2, 0);
            int first = stream.read(dst, 2, 3);
            int single = stream.read();
            int last = stream.read(dst, 5, 2);
            int eof = stream.read(dst, 1, 1);
            int empty = stream.read(dst, dst.length, 0);
            System.out.println(mode + " counts=" + zero + "," + first + "," + single + "," +
                    last + "," + eof + "," + empty + " bytes=" + Arrays.toString(dst));
            if (zero != 0 || first != 3 || single != 255 || last != 1 || eof != -1 || empty != 0 ||
                    !Arrays.equals(dst, new byte[]{99, 99, 1, 2, 3, 5, 99, 99})) failures++;
            if (stream.getNextEntry() == null || stream.read() != 42) throw new AssertionError("Next entry");
        }
    }

    public static void main(String[] args) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("one"));
            out.write(new byte[]{1, 2, 3, -1, 5});
            out.putNextEntry(new ZipEntry("two"));
            out.write(42);
        }
        byte[] zip = bytes.toByteArray();
        verify("callback", new ArchiveInputStream(new RandomAccessSource() {
            public long getSize() { return zip.length; }
            public byte[] read(long offset, int length) {
                if (offset < 0 || offset >= zip.length) return new byte[0];
                return Arrays.copyOfRange(zip, (int) offset, (int) Math.min(offset + length, zip.length));
            }
            public void close() {}
        }, false));

        File file = File.createTempFile("archive-qa-", ".zip", new File("/data/local/tmp"));
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.write(zip);
            long addr = Os.mmap(0, zip.length, OsConstants.PROT_READ, OsConstants.MAP_PRIVATE, raf.getFD(), 0);
            try {
                verify("mmap", new ArchiveInputStream(addr, zip.length, false));
            } finally {
                Os.munmap(addr, zip.length);
            }
        } finally {
            if (!file.delete()) throw new AssertionError("Temporary file cleanup");
        }
        if (failures > 0) throw new AssertionError("Invalid reads in " + failures + " modes");
    }
}
