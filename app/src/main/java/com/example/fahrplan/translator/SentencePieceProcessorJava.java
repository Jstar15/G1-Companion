package com.example.fahrplan.translator;

public class SentencePieceProcessorJava {
    private long nativePointer;

    static {
        System.loadLibrary("lc3");
    }

    public SentencePieceProcessorJava() {
        nativePointer = SentencePieceProcessorNative();
    }

    public void Load(String vocab_file) {
        LoadNative(nativePointer, vocab_file);
    }

    public int[] encode(String text) {
        return encodeNative(nativePointer, text);
    }

    public int PieceToID(String token) {
        return PieceToIDNative(nativePointer, token);
    }

    public String IDToPiece(int id) {
        return IDToPieceNative(nativePointer, id);
    }

    public String decode(int[] ids) {
        return decodeNative(nativePointer, ids);
    }

    private native long SentencePieceProcessorNative();
    private native void LoadNative(long processor, String vocab_file);
    private native int[] encodeNative(long processor, String text);
    private native int PieceToIDNative(long processor, String token);
    private native String IDToPieceNative(long processor, int id);
    private native String decodeNative(long processor, int[] ids);
}
