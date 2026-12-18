package com.gitpocket.app.core;

import android.content.Context;
import android.content.res.Configuration;

/**
 * Visual tokens for the liquid-glass UI. Two fixed palettes keep the look
 * consistent across OEM ROMs instead of depending on Material dynamic colors.
 */
public final class ThemeColors {
    public static final ThemeColors LIGHT = new ThemeColors(false);
    public static final ThemeColors DARK = new ThemeColors(true);

    public final boolean dark;
    public final int bgBase;
    public final int glassFill;
    public final int glassFillStrong;
    public final int glassStroke;
    public final int glassStrokeSoft;
    public final int textPrimary;
    public final int textSecondary;
    public final int textTertiary;
    public final int accent;
    public final int accent2;
    public final int accent3;
    public final int accentSoft;
    public final int success;
    public final int successSoft;
    public final int warning;
    public final int warningSoft;
    public final int danger;
    public final int dangerSoft;
    public final int divider;
    public final int navGlass;
    public final int navStroke;
    public final int topBar;
    public final int webBg;
    public final int inputFill;
    public final int chipFill;
    public final int btnStart;
    public final int btnEnd;
    public final int trackOff;

    private ThemeColors(boolean dark) {
        this.dark = dark;
        if (!dark) {
            bgBase = 0xFFF4F7FE;
            glassFill = 0x9EFFFFFF;
            glassFillStrong = 0xCFFAFBFF;
            glassStroke = 0xD9FFFFFF;
            glassStrokeSoft = 0x99FFFFFF;
            textPrimary = 0xFF0B1220;
            textSecondary = 0xFF596478;
            textTertiary = 0xFF8A94A8;
            accent = 0xFF2563EB;
            accent2 = 0xFF0891B2;
            accent3 = 0xFF7C3AED;
            accentSoft = 0x1F2563EB;
            success = 0xFF059669;
            successSoft = 0x1F059669;
            warning = 0xFFD97706;
            warningSoft = 0x1FD97706;
            danger = 0xFFDC2626;
            dangerSoft = 0x1FDC2626;
            divider = 0x14202E3A;
            navGlass = 0xFFFFFFFF;
            navStroke = 0xD9FFFFFF;
            topBar = 0xF4FFFFFF;
            webBg = 0xFFFFFFFF;
            inputFill = 0x8CFFFFFF;
            chipFill = 0x99FFFFFF;
            btnStart = 0xFF2563EB;
            btnEnd = 0xFF0891B2;
            trackOff = 0x33202E3A;
        } else {
            bgBase = 0xFF070B14;
            glassFill = 0x99141D2E;
            glassFillStrong = 0xCC19243A;
            glassStroke = 0x26FFFFFF;
            glassStrokeSoft = 0x14FFFFFF;
            textPrimary = 0xFFF3F6FC;
            textSecondary = 0xFFA4AEC2;
            textTertiary = 0xFF6F7A90;
            accent = 0xFF6EA8FF;
            accent2 = 0xFF22D3EE;
            accent3 = 0xFFA78BFA;
            accentSoft = 0x266EA8FF;
            success = 0xFF34D399;
            successSoft = 0x2634D399;
            warning = 0xFFFBBF24;
            warningSoft = 0x26FBBF24;
            danger = 0xFFF87171;
            dangerSoft = 0x26F87171;
            divider = 0x1FFFFFFF;
            navGlass = 0xFF141C2C;
            navStroke = 0x24FFFFFF;
            topBar = 0xF20B111D;
            webBg = 0xFF0D1117;
            inputFill = 0x14FFFFFF;
            chipFill = 0x14FFFFFF;
            btnStart = 0xFF3B82F6;
            btnEnd = 0xFF0891B2;
            trackOff = 0x33FFFFFF;
        }
    }

    public static boolean isDark(Context context) {
        int mode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    public static ThemeColors get(Context context) {
        return isDark(context) ? DARK : LIGHT;
    }
}