package android.os;

/** Compile-time stub. Non-final fields so javac emits real field reads. */
public class Build {
    public static String MODEL;
    public static String MANUFACTURER;
    public static String BRAND;
    public static String DEVICE;
    public static String PRODUCT;
    public static String FINGERPRINT;
    public static String HARDWARE;
    public static String BOARD;
    public static String SERIAL;

    public static String getSerial() {
        throw new RuntimeException("stub");
    }
}
