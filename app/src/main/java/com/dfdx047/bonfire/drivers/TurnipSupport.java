// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) 2026 DFD (dfdx047)
// Additional terms under GPLv3 Section 7(b) apply to DFD (dfdx047) contributions; see NOTICE.

package com.dfdx047.bonfire.drivers;

import android.os.Build;

import java.io.File;
import java.util.Locale;
import java.util.Map;

/**
 * Tabela de suporte ao Turnip (Mesa) por Snapdragon/Adreno (derivada de Optxbox TURNIP.md).
 */
public final class TurnipSupport {
    private TurnipSupport() {}

    public enum Level {
        STABLE,
        EXPERIMENTAL,
        UNSUPPORTED,
    }

    public static final class Gpu {
        public final String soc;
        public final int adreno;
        public final String gen;
        public final Level level;
        public final String builds;
        public final String tuDebug;

        Gpu(String soc, int adreno, String gen, Level level, String builds, String tuDebug) {
            this.soc = soc;
            this.adreno = adreno;
            this.gen = gen;
            this.level = level;
            this.builds = builds;
            this.tuDebug = tuDebug;
        }

        @Override
        public String toString() {
            return "SoC " + (soc.isEmpty() ? "?" : soc) + " Adreno " + (adreno == 0 ? "?" : adreno)
                    + " (" + (gen.isEmpty() ? "?" : gen) + ") Turnip " + level
                    + (tuDebug.isEmpty() ? "" : " TU_DEBUG=" + tuDebug);
        }
    }

    private static final String MAINLINE = "Mesa (K11MCH1, StevenMXZ, MrPurple)";
    private static final String GEN8 = "Gen8 (StevenMXZ Gen8, whitebelyash)";
    private static final String A7_PATCH = "A710/A720 (K11MCH1 Gmem, ARMSX2)";

    private static final Object[][] TABLE = {
            // a8xx
            {"SM8850", 840, "a8xx", Level.EXPERIMENTAL, GEN8, ""},
            {"SM8845", 829, "a8xx", Level.EXPERIMENTAL, GEN8, ""},
            {"SM8750", 830, "a8xx", Level.EXPERIMENTAL, GEN8, "sysmem"},
            {"CQ8725", 830, "a8xx", Level.EXPERIMENTAL, GEN8, "sysmem"},
            {"SM8735", 825, "a8xx", Level.EXPERIMENTAL, GEN8, ""},
            {"SM7635", 810, "a8xx", Level.EXPERIMENTAL, GEN8, ""},
            {"SM6650", 810, "a8xx", Level.EXPERIMENTAL, GEN8, ""},
            // a7xx
            {"SM8650", 750, "a7xx", Level.STABLE, MAINLINE, ""},
            {"SM8635", 735, "a7xx", Level.STABLE, MAINLINE, ""},
            {"SM8550", 740, "a7xx", Level.STABLE, MAINLINE, ""},
            {"SM8475", 730, "a7xx", Level.STABLE, MAINLINE, ""},
            {"SM8450", 730, "a7xx", Level.STABLE, MAINLINE, ""},
            {"SM7475", 725, "a7xx", Level.STABLE, MAINLINE, ""},
            {"SM7675", 732, "a7xx", Level.UNSUPPORTED, "-", ""},
            {"SM7750", 722, "a7xx", Level.EXPERIMENTAL, A7_PATCH, "sysmem"},
            {"SM7550", 720, "a7xx", Level.EXPERIMENTAL, A7_PATCH, "sysmem"},
            {"SM7435", 710, "a7xx", Level.EXPERIMENTAL, A7_PATCH, "sysmem"},
            {"SM6475", 710, "a7xx", Level.EXPERIMENTAL, A7_PATCH, "sysmem"},
            {"SM6450", 710, "a7xx", Level.EXPERIMENTAL, A7_PATCH, "sysmem"},
            // a6xx
            {"SM7450", 644, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM8350", 660, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM7325", 642, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM7350", 642, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM8250", 650, "a6xx", Level.STABLE, "MrPurple T19, K11MCH1 v24.3.0 R9", "push_consts_per_stage"},
            {"SM8150", 640, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM7250", 620, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM7225", 619, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM7150", 618, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM7125", 618, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM6375", 619, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM6350", 619, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM4450", 613, "a6xx", Level.EXPERIMENTAL, "whitebelyash v30+", "push_consts_per_stage"},
            {"SM4375", 619, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM4350", 619, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SM6150", 612, "a6xx", Level.EXPERIMENTAL, MAINLINE, "push_consts_per_stage"},
            {"SM6225", 610, "a6xx", Level.STABLE, "MrPurple T19", "push_consts_per_stage"},
            {"SM6125", 610, "a6xx", Level.STABLE, "MrPurple T19", "push_consts_per_stage"},
            {"SM6115", 610, "a6xx", Level.STABLE, "MrPurple T19", "push_consts_per_stage"},
            {"SM4250", 610, "a6xx", Level.STABLE, "MrPurple T19", "push_consts_per_stage"},
            {"SDM845", 630, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SDM850", 630, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SDM710", 616, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SDM712", 616, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
            {"SDM670", 615, "a6xx", Level.STABLE, MAINLINE, "push_consts_per_stage"},
    };

    private static final String[][] BOARDS = {
            {"pineapple", "SM8650"}, {"kalama", "SM8550"}, {"taro", "SM8450"}, {"cape", "SM8475"},
            {"lahaina", "SM8350"}, {"kona", "SM8250"}, {"msmnile", "SM8150"}, {"sdm845", "SDM845"},
            {"sun", "SM8750"}, {"canoe", "SM8850"}, {"trinket", "SM6125"}, {"laurel", "SM6125"},
    };

    public static Gpu detect() {
        String soc = Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null ? Build.SOC_MODEL : "";
        String model = soc.toUpperCase(Locale.ROOT);
        for (Object[] row : TABLE) {
            if (!model.isEmpty() && model.startsWith((String) row[0])) {
                return new Gpu(soc, (Integer) row[1], (String) row[2], (Level) row[3],
                        (String) row[4], (String) row[5]);
            }
        }
        String board = (Build.BOARD + " " + Build.HARDWARE + " " + Build.DEVICE).toLowerCase(Locale.ROOT);
        for (String[] b : BOARDS) {
            if (board.contains(b[0])) {
                for (Object[] row : TABLE) {
                    if (b[1].startsWith((String) row[0])) {
                        return new Gpu(soc.isEmpty() ? b[1] : soc, (Integer) row[1], (String) row[2],
                                (Level) row[3], (String) row[4], (String) row[5]);
                    }
                }
            }
        }
        boolean qualcomm = DriverRepository.INSTANCE.isAdreno();
        return new Gpu(soc, 0, "", qualcomm ? Level.EXPERIMENTAL : Level.UNSUPPORTED,
                qualcomm ? MAINLINE : "-", "");
    }

    public static void applyAutoEnv(Gpu gpu, Map<String, String> env) {
        if (!DriverRepository.INSTANCE.isAdreno()) return;
        if (!gpu.tuDebug.isEmpty()) {
            String cur = env.get("TU_DEBUG");
            env.put("TU_DEBUG", cur == null || cur.isEmpty() ? gpu.tuDebug : cur + "," + gpu.tuDebug);
        }
        if ("a6xx".equals(gpu.gen) && !env.containsKey("REX_DBZ3_VK_MAX_STORAGE_BUFFER_RANGE_MB")) {
            env.put("REX_DBZ3_VK_MAX_STORAGE_BUFFER_RANGE_MB", "512");
        }
        if ("samsung".equalsIgnoreCase(Build.MANUFACTURER) || "xiaomi".equalsIgnoreCase(Build.MANUFACTURER)) {
            env.put("FD_DEV_FEATURES", "enable_tp_ubwc_flag_hint=1");
        }
    }

    public static boolean hasKgsl() {
        return new File("/dev/kgsl-3d0").exists();
    }
}
