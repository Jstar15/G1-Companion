package com.jstar.g1companion.translator;

import java.nio.charset.StandardCharsets;

/**
 * Thin JNI bridge to sentencepiece.
 *
 * Two rules that are easy to get wrong here:
 * - Native strings are returned as UTF-8 `byte[]`, never as `jstring`. `NewStringUTF` expects
 *   modified UTF-8 and aborts ART on any 4-byte sequence (emoji, supplementary Unicode).
 * - Every processor owns native memory, so it must be `close()`d. The previous version had no
 *   destructor at all and leaked one `SentencePieceProcessor` per Tokenizer.
 */
public class SentencePieceProcessorJava implements AutoCloseable {
    private long nativePointer;

    static {
        System.loadLibrary("lc3");
    }

    public SentencePieceProcessorJava() {
        nativePointer = SentencePieceProcessorNative();
    }

    /**
     * Loads the model into the native processor.
     *
     * Every method that touches the native pointer is `synchronized` on this instance, the same
     * monitor `close()` takes. Reading the pointer under the lock and then calling JNI outside it was
     * a use-after-free: a concurrent `close()` could `delete` the C++ processor while a call was in
     * flight.
     */
    public synchronized void Load(String vocab_file) {
        long pointer = requirePointer("Load");
        if (pointer == 0L) return;
        LoadNative(pointer, vocab_file);
    }

    /** Encoded token ids, or an empty array when the processor is closed or the encode fails. */
    public synchronized int[] encode(String text) {
        long pointer = requirePointer("encode");
        if (pointer == 0L) return new int[0];
        int[] ids = encodeNative(pointer, text);
        return ids != null ? ids : new int[0];
    }

    public synchronized int PieceToID(String token) {
        long pointer = requirePointer("PieceToID");
        if (pointer == 0L) return -1;
        return PieceToIDNative(pointer, token);
    }

    public synchronized String IDToPiece(int id) {
        long pointer = requirePointer("IDToPiece");
        if (pointer == 0L) return "";
        return utf8(IDToPieceNative(pointer, id));
    }

    public synchronized String decode(int[] ids) {
        long pointer = requirePointer("decode");
        if (pointer == 0L) return "";
        return utf8(decodeNative(pointer, ids));
    }

    /** Releases the native processor. Safe to call more than once. */
    @Override
    public synchronized void close() {
        if (nativePointer != 0L) {
            DestroyNative(nativePointer);
            nativePointer = 0L;
        }
    }

    private synchronized long requirePointer(String operation) {        if (nativePointer == 0L) {
            android.util.Log.w("SentencePiece", operation + " called after close()");
        }
        return nativePointer;
    }

    private static String utf8(byte[] bytes) {
        return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    private native long SentencePieceProcessorNative();
    private native void DestroyNative(long processor);
    private native void LoadNative(long processor, String vocab_file);
    private native int[] encodeNative(long processor, String text);
    private native int PieceToIDNative(long processor, String token);
    private native byte[] IDToPieceNative(long processor, int id);
    private native byte[] decodeNative(long processor, int[] ids);
}
