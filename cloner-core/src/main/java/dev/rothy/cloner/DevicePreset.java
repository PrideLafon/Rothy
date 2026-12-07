package dev.rothy.cloner;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A device profile for Build spoofing. The values are representative
 * examples of each model's build properties, not copies of a specific
 * firmware release.
 */
public final class DevicePreset {
    public final String id;
    public final String marketingName;
    public final String manufacturer;
    public final String brand;
    public final String model;
    public final String device;
    public final String product;
    public final String hardware;
    public final String board;
    public final String fingerprint;

    DevicePreset(String id, String marketingName, String manufacturer, String brand,
            String model, String device, String product, String hardware, String board,
            String fingerprint) {
        this.id = id;
        this.marketingName = marketingName;
        this.manufacturer = manufacturer;
        this.brand = brand;
        this.model = model;
        this.device = device;
        this.product = product;
        this.hardware = hardware;
        this.board = board;
        this.fingerprint = fingerprint;
    }

    /** All built-in presets. */
    public static final List<DevicePreset> ALL = Collections.unmodifiableList(Arrays.asList(
            new DevicePreset("pixel8", "Pixel 8", "Google", "google", "Pixel 8",
                    "shiba", "shiba", "shiba", "shiba",
                    "google/shiba/shiba:14/AP2A.240805.005/12025142:user/release-keys"),
            new DevicePreset("galaxy-s24", "Galaxy S24", "samsung", "samsung", "SM-S921B",
                    "e1s", "e1sxxx", "s5e9945", "s5e9945",
                    "samsung/e1sxxx/e1s:14/UP1A.231005.007/S921BXXU1AXB4:user/release-keys"),
            new DevicePreset("galaxy-a54", "Galaxy A54 5G", "samsung", "samsung", "SM-A546E",
                    "a54x", "a54xnaxx", "s5e8835", "s5e8835",
                    "samsung/a54xnaxx/a54x:14/UP1A.231005.007/A546EXXU7CXB1:user/release-keys"),
            new DevicePreset("xiaomi-13", "Xiaomi 13", "Xiaomi", "Xiaomi", "2211133G",
                    "fuxi", "fuxi_global", "qcom", "kalama",
                    "Xiaomi/fuxi_global/fuxi:14/UKQ1.230804.001/V816.0.5.0.UMCMIXM:user/release-keys"),
            new DevicePreset("oneplus-12", "OnePlus 12", "OnePlus", "OnePlus", "CPH2581",
                    "OP595DL1", "CPH2581EEA", "qcom", "pineapple",
                    "OnePlus/CPH2581EEA/OP595DL1:14/UKQ1.230924.001/T.R4T2.1a1b3c4-1:user/release-keys"),
            new DevicePreset("tecno-camon20", "TECNO CAMON 20", "TECNO", "TECNO", "TECNO CK7n",
                    "TECNO-CK7n", "CK7n-OP", "mt6789", "k6789v1_64",
                    "TECNO/CK7n-OP/TECNO-CK7n:13/TP1A.220624.014/240315V1069:user/release-keys"),
            new DevicePreset("infinix-note30", "Infinix NOTE 30", "INFINIX", "Infinix",
                    "Infinix X6833B", "Infinix-X6833B", "X6833B-GL", "mt6789", "k6789v1_64",
                    "Infinix/X6833B-GL/Infinix-X6833B:13/TP1A.220624.014/240410V1203:user/release-keys")));

    /**
     * Finds a preset by id.
     *
     * @param id preset id, e.g. {@code pixel8}
     * @return the preset
     * @throws IllegalArgumentException if unknown
     */
    public static DevicePreset byId(String id) {
        for (DevicePreset p : ALL) {
            if (p.id.equalsIgnoreCase(id)) {
                return p;
            }
        }
        throw new IllegalArgumentException("Unknown device preset: " + id);
    }
}
