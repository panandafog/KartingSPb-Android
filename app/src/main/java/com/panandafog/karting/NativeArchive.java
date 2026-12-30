package com.panandafog.karting;

public final class NativeArchive {
    // The Robolectric classloaders share this single JNI host for radio and club configuration.
    private NativeArchive() {}
    static { System.loadLibrary("KartingAndroid"); }

    // Values correspond to Input in the Swift bridge.
    private static native byte[] decode(byte[] input, long id, String track, long cursor, int kind);

    static byte[] parse(byte[] html, long heatID, String track, long cursor, boolean kartChrono) {
        return decode(html, heatID, track, cursor, kartChrono ? 1 : 0);
    }

    static byte[] profile(byte[] html, long driverID, String track) {
        return decode(html, driverID, track, 0, 2);
    }

    static byte[] ranking(byte[] html, String track, boolean karts) {
        return decode(html, 0, track, 0, karts ? 4 : 3);
    }

    static byte[] history(byte[] input, String track) {
        return decode(input, 0, track, 0, 5);
    }

    static byte[] results(byte[] input, String track) {
        return decode(input, 0, track, 0, 6);
    }

    static byte[] protocolLinks(byte[] input, String track) {
        return decode(input, 0, track, 0, 7);
    }

    static byte[] liveLinks(byte[] input, String track) {
        return decode(input, 0, track, 0, 8);
    }

    static byte[] configuration(byte[] input, String track) {
        return decode(input, 0, track, 0, 9);
    }

    static byte[] frame(byte[] input, long stream, String track, boolean direct) {
        return decode(input, stream, track, 0, direct ? 11 : 10);
    }

    static byte[] account(byte[] input, String track) {
        return decode(input, 0, track, 0, 12);
    }

    static byte[] scan(byte[] input, String track) {
        return decode(input, 0, track, 0, 13);
    }

    public static byte[] provider(byte[] input, String track) {
        return decode(input, 0, track, 0, 14);
    }

    static byte[] directory(byte[] input, String track) {
        return decode(input, 0, track, 0, 15);
    }

    static byte[] observedPace(byte[] input, String track) {
        return decode(input, 0, track, 0, 24);
    }

    static byte[] progress(byte[] input, String track) {
        return decode(input, 0, track, 0, 16);
    }

    static byte[] kartSample(byte[] html, long kart, String track) {
        return decode(html, kart, track, 0, 17);
    }

    static byte[] kartScores(byte[] samples, int days, String track) {
        return decode(samples, days, track, 0, 18);
    }

    static byte[] personal(byte[] input, String track) {
        return decode(input, 0, track, 0, 19);
    }

    public static byte[] radio(byte[] input, String track) {
        return decode(input, 0, track, 0, 20);
    }

    static byte[] primo(byte[] input) {
        return decode(input, 0, "primo", 0, 21);
    }

    static byte[] apexPolling(byte[] input, long stream) {
        return decode(input, stream, "primo", 0, 22);
    }

    static byte[] primoCabinet(byte[] input) {
        return decode(input, 0, "primo", 0, 23);
    }

    static byte[] driveCaution(byte[] input, long stream) {
        return decode(input, stream, "drive", 0, 25);
    }

    static native void closeStream(long stream);
}
