/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches-library/pull/63
 *
 * File-Specific License Notice (GPLv3 Section 7 Terms)
 *
 * This file is part of the Morphe project and is licensed under
 * the GNU General Public License version 3 (GPLv3), with the Additional
 * Terms under Section 7 described in the LICENSE file.
 *
 * https://www.gnu.org/licenses/gpl-3.0.html
 *
 * Section 7b: Notice Preservation
 * -------------------------------
 * This entire comment block must be preserved in all copies,
 * distributions, and derivative works of this file, in both
 * original and modified source forms.
 *
 * Portions of this software are provided "AS IS" by the Morphe software project.
 * Any express or implied warranties, including the implied warranties of
 * merchantability and fitness for a particular purpose, are disclaimed.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class TombstoneFormatterTest {

    /**
     * Builds protobuf messages for the tests.
     */
    private static final class Proto {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();

        Proto varint(int field, long value) {
            writeVarint(((long) field << 3));
            writeVarint(value);
            return this;
        }

        Proto bytes(int field, byte[] value) {
            writeVarint(((long) field << 3) | 2);
            writeVarint(value.length);
            output.write(value, 0, value.length);
            return this;
        }

        Proto string(int field, String value) {
            return bytes(field, value.getBytes(StandardCharsets.UTF_8));
        }

        Proto message(int field, Proto value) {
            return bytes(field, value.build());
        }

        Proto fixed32(int field) {
            writeVarint(((long) field << 3) | 5);
            output.write(new byte[4], 0, 4);
            return this;
        }

        Proto fixed64(int field) {
            writeVarint(((long) field << 3) | 1);
            output.write(new byte[8], 0, 8);
            return this;
        }

        byte[] build() {
            return output.toByteArray();
        }

        private void writeVarint(long value) {
            while ((value & ~0x7FL) != 0) {
                output.write((int) ((value & 0x7F) | 0x80));
                value >>>= 7;
            }
            output.write((int) value);
        }
    }

    private static Proto frame(long relativePc, String fileName, String functionName,
                               long functionOffset, String buildId) {
        return new Proto()
                .varint(1, relativePc)
                .varint(2, relativePc + 0x7000000000L) // Absolute pc, not shown.
                .string(4, functionName)
                .varint(5, functionOffset)
                .string(6, fileName)
                .string(8, buildId);
    }

    private static Proto threadEntry(int id, Proto thread) {
        return new Proto().varint(1, id).message(2, thread);
    }

    @Test
    public void testFormat() throws IOException {
        Proto crashedThread = new Proto()
                .varint(1, 4321)
                .string(2, "RenderThread")
                .message(3, new Proto().string(1, "x0").varint(2, 0)) // Register, not shown.
                .message(4, frame(0x4f2a4, "/apex/com.android.runtime/lib64/bionic/libc.so", "abort", 164, "abc123"))
                .message(4, new Proto().varint(1, 0x1234).string(6, "/data/app/base.apk").varint(7, 0x8000))
                .string(7, "Some frames may be missing");

        Proto otherThread = new Proto()
                .varint(1, 1111)
                .string(2, "main")
                .message(4, frame(0x10, "/system/lib64/libother.so", "other", 4, ""));

        Proto signal = new Proto()
                .varint(1, 11)
                .string(2, "SIGSEGV")
                .varint(3, 1)
                .string(4, "SEGV_MAPERR")
                .varint(8, 1)
                .varint(9, 0)
                .fixed32(999); // Unknown field.

        Proto logBuffer = new Proto()
                .string(1, "main")
                .message(2, new Proto()
                        .string(1, "12-13 10:00:00.000")
                        .varint(2, 1234)
                        .varint(3, 4321)
                        .varint(4, 6)
                        .string(5, "morphe")
                        .string(6, "Something failed\n"));

        byte[] tombstone = new Proto()
                .varint(1, 1) // arm64
                .string(2, "google/device/device:14/ABC/123:user/release-keys")
                .string(4, "2026-12-13 10:00:00.000000000+0000")
                .varint(5, 1234)
                .varint(6, 4321)
                .string(9, "com.example.app")
                .message(10, signal)
                .string(14, "Fatal error")
                .message(15, new Proto().string(1, "null pointer dereference"))
                .message(16, threadEntry(1111, otherThread))
                .message(16, threadEntry(4321, crashedThread))
                .message(17, new Proto().string(7, "/system/lib64/libc.so")) // Memory mapping, not shown.
                .message(18, logBuffer)
                .fixed64(1000) // Unknown field.
                .build();

        String expected = """
                Build fingerprint: 'google/device/device:14/ABC/123:user/release-keys'
                ABI: 'arm64'
                Timestamp: 2026-12-13 10:00:00.000000000+0000
                Cmdline: com.example.app
                pid: 1234, tid: 4321, name: RenderThread
                signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0000000000000000
                Abort message: 'Fatal error'
                Cause: null pointer dereference

                Backtrace:
                    #00 pc 000000000004f2a4  /apex/com.android.runtime/lib64/bionic/libc.so (abort+164) (BuildId: abc123)
                    #01 pc 0000000000001234  /data/app/base.apk (offset 0x8000)
                    NOTE: Some frames may be missing

                Logcat (main):
                12-13 10:00:00.000 1234 4321 E morphe: Something failed
                """;

        assertEquals(expected, TombstoneFormatter.format(tombstone));
    }

    @Test
    public void testNegativeSignalValuesAnd32Bit() throws IOException {
        Proto signal = new Proto()
                .varint(1, 6)
                .string(2, "SIGABRT")
                .varint(3, -6) // SI_TKILL, a sign extended int32.
                .string(4, "SI_TKILL")
                .varint(5, 1)
                .varint(6, 10123)
                .varint(7, 1234);

        byte[] tombstone = new Proto()
                .varint(1, 0) // arm
                .varint(5, 1234)
                .varint(6, 1234)
                .message(10, signal)
                .message(16, threadEntry(1234, new Proto()
                        .string(2, "main")
                        .message(4, frame(0x1a2b, "/system/lib/libc.so", "abort", 8, ""))))
                .build();

        String expected = """
                ABI: 'arm'
                pid: 1234, tid: 1234, name: main
                signal 6 (SIGABRT), code -6 (SI_TKILL) from pid 1234, uid 10123, fault addr --------

                Backtrace:
                    #00 pc 00001a2b  /system/lib/libc.so (abort+8)
                """;

        assertEquals(expected, TombstoneFormatter.format(tombstone));
    }

    @Test
    public void testMissingThread() throws IOException {
        byte[] tombstone = new Proto().varint(5, 1).varint(6, 2).build();

        String expected = """
                ABI: 'unknown'
                pid: 1, tid: 2, name: Unknown

                Backtrace:
                    Crashed thread not found in tombstone
                """;

        assertEquals(expected, TombstoneFormatter.format(tombstone));
    }

    @Test
    public void testTruncatedTombstone() {
        byte[] tombstone = new Proto().string(2, "fingerprint").build();
        byte[] truncated = java.util.Arrays.copyOf(tombstone, tombstone.length - 3);

        assertThrows(IOException.class, () -> TombstoneFormatter.format(truncated));
    }
}
