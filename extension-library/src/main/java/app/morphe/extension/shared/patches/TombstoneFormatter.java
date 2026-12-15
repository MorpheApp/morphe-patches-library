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

import androidx.annotation.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Converts a native crash tombstone into text similar to what debuggerd writes to logcat.
 * <p>
 * The tombstone is the protobuf message defined in AOSP system/core/debuggerd/proto/tombstone.proto.
 * Only the fields useful for a crash report are decoded: the crash signal, abort message,
 * causes, the backtrace of the crashed thread, and the log lines of the crashed process.
 * Unknown fields are skipped, so newer tombstone versions can still be read.
 */
final class TombstoneFormatter {

    // Tombstone fields.
    private static final int TOMBSTONE_ARCH = 1;
    private static final int TOMBSTONE_BUILD_FINGERPRINT = 2;
    private static final int TOMBSTONE_TIMESTAMP = 4;
    private static final int TOMBSTONE_PID = 5;
    private static final int TOMBSTONE_TID = 6;
    private static final int TOMBSTONE_COMMAND_LINE = 9;
    private static final int TOMBSTONE_SIGNAL_INFO = 10;
    private static final int TOMBSTONE_ABORT_MESSAGE = 14;
    private static final int TOMBSTONE_CAUSES = 15;
    private static final int TOMBSTONE_THREADS = 16;
    private static final int TOMBSTONE_LOG_BUFFERS = 18;

    // Architecture enum values.
    private static final int ARCH_ARM32 = 0;
    private static final int ARCH_X86 = 2;

    // Map entry fields.
    private static final int MAP_KEY = 1;
    private static final int MAP_VALUE = 2;

    // Signal fields.
    private static final int SIGNAL_NUMBER = 1;
    private static final int SIGNAL_NAME = 2;
    private static final int SIGNAL_CODE = 3;
    private static final int SIGNAL_CODE_NAME = 4;
    private static final int SIGNAL_HAS_SENDER = 5;
    private static final int SIGNAL_SENDER_UID = 6;
    private static final int SIGNAL_SENDER_PID = 7;
    private static final int SIGNAL_HAS_FAULT_ADDRESS = 8;
    private static final int SIGNAL_FAULT_ADDRESS = 9;

    // Cause fields.
    private static final int CAUSE_HUMAN_READABLE = 1;

    // Thread fields.
    private static final int THREAD_ID = 1;
    private static final int THREAD_NAME = 2;
    private static final int THREAD_CURRENT_BACKTRACE = 4;
    private static final int THREAD_BACKTRACE_NOTE = 7;

    // BacktraceFrame fields.
    private static final int FRAME_REL_PC = 1;
    private static final int FRAME_FUNCTION_NAME = 4;
    private static final int FRAME_FUNCTION_OFFSET = 5;
    private static final int FRAME_FILE_NAME = 6;
    private static final int FRAME_FILE_MAP_OFFSET = 7;
    private static final int FRAME_BUILD_ID = 8;

    // LogBuffer fields.
    private static final int LOG_BUFFER_NAME = 1;
    private static final int LOG_BUFFER_LOGS = 2;

    // LogMessage fields.
    private static final int LOG_TIMESTAMP = 1;
    private static final int LOG_PID = 2;
    private static final int LOG_TID = 3;
    private static final int LOG_PRIORITY = 4;
    private static final int LOG_TAG = 5;
    private static final int LOG_MESSAGE = 6;

    /**
     * Android log priorities, indexed by priority value.
     */
    private static final String LOG_PRIORITY_LETTERS = "??VDIWEF";

    private TombstoneFormatter() {
    }

    /**
     * @param tombstone Protobuf tombstone from ApplicationExitInfo.getTraceInputStream().
     * @throws IOException If the tombstone is not valid protobuf.
     */
    static String format(byte[] tombstone) throws IOException {
        int arch = -1;
        String buildFingerprint = null;
        String timestamp = null;
        long pid = 0;
        long tid = 0;
        List<String> commandLine = new ArrayList<>();
        byte[] signalInfo = null;
        String abortMessage = null;
        List<String> causes = new ArrayList<>();
        List<byte[]> threadEntries = new ArrayList<>();
        List<byte[]> logBuffers = new ArrayList<>();

        ProtoReader reader = new ProtoReader(tombstone);
        while (reader.nextField()) {
            switch (reader.fieldNumber) {
                case TOMBSTONE_ARCH -> arch = (int) reader.readVarintOrSkip();
                case TOMBSTONE_BUILD_FINGERPRINT -> buildFingerprint = reader.readStringOrSkip();
                case TOMBSTONE_TIMESTAMP -> timestamp = reader.readStringOrSkip();
                case TOMBSTONE_PID -> pid = reader.readVarintOrSkip();
                case TOMBSTONE_TID -> tid = reader.readVarintOrSkip();
                case TOMBSTONE_COMMAND_LINE -> addIfNotNull(commandLine, reader.readStringOrSkip());
                case TOMBSTONE_SIGNAL_INFO -> signalInfo = reader.readBytesOrSkip();
                case TOMBSTONE_ABORT_MESSAGE -> abortMessage = reader.readStringOrSkip();
                case TOMBSTONE_CAUSES -> addIfNotNull(causes, readCause(reader.readBytesOrSkip()));
                case TOMBSTONE_THREADS -> addIfNotNull(threadEntries, reader.readBytesOrSkip());
                case TOMBSTONE_LOG_BUFFERS -> addIfNotNull(logBuffers, reader.readBytesOrSkip());
                default -> reader.skipField();
            }
        }

        StringBuilder builder = new StringBuilder();
        if (buildFingerprint != null) {
            builder.append("Build fingerprint: '").append(buildFingerprint).append("'\n");
        }
        builder.append("ABI: '").append(getArchName(arch)).append("'\n");
        if (timestamp != null) {
            builder.append("Timestamp: ").append(timestamp).append('\n');
        }
        if (!commandLine.isEmpty()) {
            builder.append("Cmdline:");
            for (String argument : commandLine) {
                builder.append(' ').append(argument);
            }
            builder.append('\n');
        }

        byte[] crashedThread = findThread(threadEntries, tid);
        String threadName = crashedThread != null ? readThreadName(crashedThread) : null;
        builder.append("pid: ").append(pid).append(", tid: ").append(tid)
                .append(", name: ").append(threadName != null ? threadName : "Unknown").append('\n');

        if (signalInfo != null) {
            builder.append(formatSignal(signalInfo, arch)).append('\n');
        }
        if (abortMessage != null && !abortMessage.isEmpty()) {
            builder.append("Abort message: '").append(abortMessage).append("'\n");
        }
        for (String cause : causes) {
            builder.append("Cause: ").append(cause).append('\n');
        }

        builder.append("\nBacktrace:\n");
        if (crashedThread != null) {
            formatBacktrace(builder, crashedThread, arch);
        } else {
            builder.append("    Crashed thread not found in tombstone\n");
        }

        for (byte[] logBuffer : logBuffers) {
            formatLogBuffer(builder, logBuffer);
        }

        return builder.toString();
    }

    private static <T> void addIfNotNull(List<T> list, @Nullable T value) {
        if (value != null) {
            list.add(value);
        }
    }

    private static String getArchName(int arch) {
        return switch (arch) {
            case 0 -> "arm";
            case 1 -> "arm64";
            case 2 -> "x86";
            case 3 -> "x86_64";
            case 4 -> "riscv64";
            default -> "unknown";
        };
    }

    private static boolean is32Bit(int arch) {
        return arch == ARCH_ARM32 || arch == ARCH_X86;
    }

    private static String formatAddress(long address, int arch) {
        return is32Bit(arch)
                ? String.format(Locale.US, "%08x", address)
                : String.format(Locale.US, "%016x", address);
    }

    @Nullable
    private static String readCause(@Nullable byte[] cause) throws IOException {
        if (cause == null) {
            return null;
        }
        ProtoReader reader = new ProtoReader(cause);
        while (reader.nextField()) {
            if (reader.fieldNumber == CAUSE_HUMAN_READABLE) {
                return reader.readStringOrSkip();
            }
            reader.skipField();
        }
        return null;
    }

    /**
     * @param threadEntries Entries of the tombstone threads map, keyed by thread id.
     */
    @Nullable
    private static byte[] findThread(List<byte[]> threadEntries, long tid) throws IOException {
        for (byte[] entry : threadEntries) {
            long key = -1;
            byte[] thread = null;

            ProtoReader reader = new ProtoReader(entry);
            while (reader.nextField()) {
                switch (reader.fieldNumber) {
                    case MAP_KEY -> key = reader.readVarintOrSkip();
                    case MAP_VALUE -> thread = reader.readBytesOrSkip();
                    default -> reader.skipField();
                }
            }

            if (key == tid && thread != null) {
                return thread;
            }
        }
        return null;
    }

    @Nullable
    private static String readThreadName(byte[] thread) throws IOException {
        ProtoReader reader = new ProtoReader(thread);
        while (reader.nextField()) {
            if (reader.fieldNumber == THREAD_NAME) {
                return reader.readStringOrSkip();
            }
            reader.skipField();
        }
        return null;
    }

    private static String formatSignal(byte[] signal, int arch) throws IOException {
        long number = 0;
        String name = null;
        long code = 0;
        String codeName = null;
        boolean hasSender = false;
        long senderUid = 0;
        long senderPid = 0;
        boolean hasFaultAddress = false;
        long faultAddress = 0;

        ProtoReader reader = new ProtoReader(signal);
        while (reader.nextField()) {
            switch (reader.fieldNumber) {
                case SIGNAL_NUMBER -> number = reader.readVarintOrSkip();
                case SIGNAL_NAME -> name = reader.readStringOrSkip();
                case SIGNAL_CODE -> code = reader.readVarintOrSkip();
                case SIGNAL_CODE_NAME -> codeName = reader.readStringOrSkip();
                case SIGNAL_HAS_SENDER -> hasSender = reader.readVarintOrSkip() != 0;
                case SIGNAL_SENDER_UID -> senderUid = reader.readVarintOrSkip();
                case SIGNAL_SENDER_PID -> senderPid = reader.readVarintOrSkip();
                case SIGNAL_HAS_FAULT_ADDRESS -> hasFaultAddress = reader.readVarintOrSkip() != 0;
                case SIGNAL_FAULT_ADDRESS -> faultAddress = reader.readVarintOrSkip();
                default -> reader.skipField();
            }
        }

        // int32 values are sign extended varints.
        StringBuilder builder = new StringBuilder();
        builder.append("signal ").append((int) number).append(" (").append(name).append("), code ")
                .append((int) code).append(" (").append(codeName).append(')');
        if (hasSender) {
            builder.append(" from pid ").append((int) senderPid).append(", uid ").append((int) senderUid);
        }
        builder.append(", fault addr ");
        builder.append(hasFaultAddress ? "0x" + formatAddress(faultAddress, arch) : "--------");
        return builder.toString();
    }

    private static void formatBacktrace(StringBuilder builder, byte[] thread, int arch) throws IOException {
        List<String> notes = new ArrayList<>();
        int frameIndex = 0;

        ProtoReader reader = new ProtoReader(thread);
        while (reader.nextField()) {
            switch (reader.fieldNumber) {
                case THREAD_BACKTRACE_NOTE -> addIfNotNull(notes, reader.readStringOrSkip());
                case THREAD_CURRENT_BACKTRACE -> {
                    byte[] frame = reader.readBytesOrSkip();
                    if (frame != null) {
                        builder.append(formatFrame(frame, frameIndex++, arch)).append('\n');
                    }
                }
                default -> reader.skipField();
            }
        }

        for (String note : notes) {
            builder.append("    NOTE: ").append(note).append('\n');
        }
    }

    private static String formatFrame(byte[] frame, int index, int arch) throws IOException {
        long relativePc = 0;
        String functionName = null;
        long functionOffset = 0;
        String fileName = null;
        long fileMapOffset = 0;
        String buildId = null;

        ProtoReader reader = new ProtoReader(frame);
        while (reader.nextField()) {
            switch (reader.fieldNumber) {
                case FRAME_REL_PC -> relativePc = reader.readVarintOrSkip();
                case FRAME_FUNCTION_NAME -> functionName = reader.readStringOrSkip();
                case FRAME_FUNCTION_OFFSET -> functionOffset = reader.readVarintOrSkip();
                case FRAME_FILE_NAME -> fileName = reader.readStringOrSkip();
                case FRAME_FILE_MAP_OFFSET -> fileMapOffset = reader.readVarintOrSkip();
                case FRAME_BUILD_ID -> buildId = reader.readStringOrSkip();
                default -> reader.skipField();
            }
        }

        StringBuilder builder = new StringBuilder();
        builder.append(String.format(Locale.US, "    #%02d pc ", index))
                .append(formatAddress(relativePc, arch)).append("  ")
                .append(fileName != null && !fileName.isEmpty() ? fileName : "<unknown>");
        if (fileMapOffset != 0) {
            builder.append(String.format(Locale.US, " (offset 0x%x)", fileMapOffset));
        }
        if (functionName != null && !functionName.isEmpty()) {
            builder.append(" (").append(functionName).append('+').append(functionOffset).append(')');
        }
        if (buildId != null && !buildId.isEmpty()) {
            builder.append(" (BuildId: ").append(buildId).append(')');
        }
        return builder.toString();
    }

    private static void formatLogBuffer(StringBuilder builder, byte[] logBuffer) throws IOException {
        String name = null;
        List<String> lines = new ArrayList<>();

        ProtoReader reader = new ProtoReader(logBuffer);
        while (reader.nextField()) {
            switch (reader.fieldNumber) {
                case LOG_BUFFER_NAME -> name = reader.readStringOrSkip();
                case LOG_BUFFER_LOGS -> {
                    byte[] message = reader.readBytesOrSkip();
                    if (message != null) {
                        lines.add(formatLogMessage(message));
                    }
                }
                default -> reader.skipField();
            }
        }

        if (lines.isEmpty()) {
            return;
        }

        builder.append("\nLogcat (").append(name != null ? name : "unknown").append("):\n");
        for (String line : lines) {
            builder.append(line).append('\n');
        }
    }

    private static String formatLogMessage(byte[] message) throws IOException {
        String timestamp = "";
        long pid = 0;
        long tid = 0;
        long priority = 0;
        String tag = "";
        String text = "";

        ProtoReader reader = new ProtoReader(message);
        while (reader.nextField()) {
            switch (reader.fieldNumber) {
                case LOG_TIMESTAMP -> timestamp = reader.readStringOrSkip();
                case LOG_PID -> pid = reader.readVarintOrSkip();
                case LOG_TID -> tid = reader.readVarintOrSkip();
                case LOG_PRIORITY -> priority = reader.readVarintOrSkip();
                case LOG_TAG -> tag = reader.readStringOrSkip();
                case LOG_MESSAGE -> text = reader.readStringOrSkip();
                default -> reader.skipField();
            }
        }

        char priorityLetter = priority >= 0 && priority < LOG_PRIORITY_LETTERS.length()
                ? LOG_PRIORITY_LETTERS.charAt((int) priority)
                : '?';
        // Messages can end with a newline, which would leave a blank line in the log.
        String trimmedText = text != null ? text.replaceAll("\\s+$", "") : "";

        return (timestamp != null ? timestamp : "") + " " + pid + " " + tid + " "
                + priorityLetter + " " + (tag != null ? tag : "") + ": " + trimmedText;
    }

    /**
     * Minimal protobuf wire format reader.
     */
    private static final class ProtoReader {
        private static final int WIRE_TYPE_VARINT = 0;
        private static final int WIRE_TYPE_FIXED64 = 1;
        private static final int WIRE_TYPE_LENGTH_DELIMITED = 2;
        private static final int WIRE_TYPE_FIXED32 = 5;

        private final byte[] data;
        private int position;
        int fieldNumber;
        int wireType;

        ProtoReader(byte[] data) {
            this.data = data;
        }

        /**
         * @return If a field was read. The field value must then be read or skipped.
         */
        boolean nextField() throws IOException {
            if (position >= data.length) {
                return false;
            }
            long tag = readVarint();
            fieldNumber = (int) (tag >>> 3);
            wireType = (int) (tag & 0x7);
            return true;
        }

        /**
         * @return The varint value, or 0 if the field has a different wire type.
         */
        long readVarintOrSkip() throws IOException {
            if (wireType != WIRE_TYPE_VARINT) {
                skipField();
                return 0;
            }
            return readVarint();
        }

        /**
         * @return The field bytes, or null if the field has a different wire type.
         */
        @Nullable
        byte[] readBytesOrSkip() throws IOException {
            if (wireType != WIRE_TYPE_LENGTH_DELIMITED) {
                skipField();
                return null;
            }
            int length = readLength();
            byte[] bytes = Arrays.copyOfRange(data, position, position + length);
            position += length;
            return bytes;
        }

        /**
         * @return The field string, or null if the field has a different wire type.
         */
        @Nullable
        String readStringOrSkip() throws IOException {
            byte[] bytes = readBytesOrSkip();
            return bytes != null ? new String(bytes, StandardCharsets.UTF_8) : null;
        }

        void skipField() throws IOException {
            switch (wireType) {
                case WIRE_TYPE_VARINT -> readVarint();
                case WIRE_TYPE_FIXED64 -> skipBytes(8);
                case WIRE_TYPE_LENGTH_DELIMITED -> skipBytes(readLength());
                case WIRE_TYPE_FIXED32 -> skipBytes(4);
                default -> throw new IOException("Unsupported wire type: " + wireType);
            }
        }

        private long readVarint() throws IOException {
            long result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (position >= data.length) {
                    throw new IOException("Truncated varint");
                }
                byte b = data[position++];
                result |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    return result;
                }
            }
            throw new IOException("Malformed varint");
        }

        private int readLength() throws IOException {
            long length = readVarint();
            if (length < 0 || length > data.length - position) {
                throw new IOException("Invalid field length: " + length);
            }
            return (int) length;
        }

        private void skipBytes(int count) throws IOException {
            if (count > data.length - position) {
                throw new IOException("Truncated field");
            }
            position += count;
        }
    }
}
