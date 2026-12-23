package com.kat.bridge;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Native Android translation of the shadcn/ui design system.
 *
 * shadcn is a web component system, so this class carries its semantic
 * tokens and component recipes into native views instead of importing web
 * code. v5.2 palette: Obsidian density + Vercel Geist monochrome
 * (true black, neutral greys, hairlines, typography-led) + Apple
 * Health data visuals (rings, big numbers, bars). Violet is reserved
 * for active states and rings only.
 *
 * Component mapping used by the app:
 *   Card       -> card() / cardGradient()
 *   Button     -> buttonBackground(Variant)
 *   Badge      -> badgeBackground(Variant), styleBadge()
 *   Input      -> inputBackground(focused), styleInput()
 *   Switch     -> switchTrackOff/On + ring
 *   Separator  -> separator()
 *   Tabs       -> muted track + accent selected surface
 *   Dialog     -> styleDialog() plus the matching XML theme
 *   Toast      -> popover surface + border + ring accent
 */
public final class Shadcn {
    private Shadcn() {}

    // ---------- semantic color tokens (dark + light, v5.3) ----------
    // Tokens are mutable so the Home sun/moon toggle can switch the
    // whole app between the Vercel/Obsidian dark theme and its light
    // variant (white, black text, neutral greys, violet rings/active).
    // Call load(Context) before building any UI; toggle recreates the
    // activity so every surface re-reads the tokens.
    public static boolean light = false;

    public static int BACKGROUND, FOREGROUND, CARD, CARD_GRADIENT_START,
        CARD_GRADIENT_END, CARD_FOREGROUND, POPOVER, POPOVER_FOREGROUND,
        PRIMARY, PRIMARY_HOVER, PRIMARY_PRESSED, PRIMARY_FOREGROUND,
        PRIMARY_SOFT, SECONDARY, SECONDARY_FOREGROUND, MUTED,
        MUTED_FOREGROUND, MUTED_FOREGROUND_TERTIARY, ACCENT,
        ACCENT_FOREGROUND, DESTRUCTIVE, DESTRUCTIVE_FOREGROUND, BORDER,
        INPUT, RING, SEPARATOR_COLOR, SUCCESS, WARNING, INFO, EMERALD,
        TEAL, SWITCH_TRACK_OFF, SWITCH_TRACK_ON, SWITCH_THUMB;

    static { apply(false); }

    public static void apply(boolean lightTheme) {
        light = lightTheme;
        if (light) {
            BACKGROUND = c("#FAFAFA"); FOREGROUND = c("#0A0A0A");
            CARD = c("#FFFFFF"); CARD_GRADIENT_START = CARD;
            CARD_GRADIENT_END = CARD; CARD_FOREGROUND = FOREGROUND;
            POPOVER = c("#FFFFFF"); POPOVER_FOREGROUND = FOREGROUND;
            PRIMARY = c("#6C5CE7"); PRIMARY_HOVER = c("#5A4BD1");
            PRIMARY_PRESSED = c("#4C3EC4"); PRIMARY_FOREGROUND = Color.WHITE;
            PRIMARY_SOFT = c("#6C5CE7");
            SECONDARY = c("#F5F5F5"); SECONDARY_FOREGROUND = FOREGROUND;
            MUTED = c("#F5F5F5"); MUTED_FOREGROUND = c("#666666");
            MUTED_FOREGROUND_TERTIARY = c("#999999");
            ACCENT = c("#EAEAEA"); ACCENT_FOREGROUND = FOREGROUND;
            DESTRUCTIVE = c("#E5484D"); DESTRUCTIVE_FOREGROUND = Color.WHITE;
            BORDER = c("#EAEAEA"); INPUT = c("#D4D4D4");
            RING = Color.argb(120, 108, 92, 231);
            SEPARATOR_COLOR = c("#EAEAEA");
            SUCCESS = c("#30A46C"); WARNING = c("#F76B15");
            INFO = c("#0070F3"); EMERALD = c("#30A46C");
            TEAL = c("#0E7490");
            SWITCH_TRACK_OFF = c("#E5E5E5"); SWITCH_TRACK_ON = PRIMARY;
            SWITCH_THUMB = Color.WHITE;
        } else {
            BACKGROUND = c("#000000"); FOREGROUND = c("#FAFAFA");
            CARD = c("#0A0A0A"); CARD_GRADIENT_START = CARD;
            CARD_GRADIENT_END = CARD; CARD_FOREGROUND = FOREGROUND;
            POPOVER = c("#0A0A0A"); POPOVER_FOREGROUND = FOREGROUND;
            PRIMARY = c("#C5B6FF"); PRIMARY_HOVER = c("#D3C6FF");
            PRIMARY_PRESSED = c("#B3A1F5");
            PRIMARY_FOREGROUND = c("#181420"); PRIMARY_SOFT = c("#C5B6FF");
            SECONDARY = c("#171717"); SECONDARY_FOREGROUND = FOREGROUND;
            MUTED = c("#171717"); MUTED_FOREGROUND = c("#A3A3A3");
            MUTED_FOREGROUND_TERTIARY = c("#737373");
            ACCENT = c("#262626"); ACCENT_FOREGROUND = c("#FAFAFA");
            DESTRUCTIVE = c("#FF453A"); DESTRUCTIVE_FOREGROUND = Color.WHITE;
            BORDER = c("#262626"); INPUT = c("#404040");
            RING = Color.argb(150, 197, 182, 255);
            SEPARATOR_COLOR = c("#1F1F1F");
            SUCCESS = c("#30D158"); WARNING = c("#FF9F0A");
            INFO = c("#5E8BFF"); EMERALD = c("#10B981");
            TEAL = c("#64D2FF");
            SWITCH_TRACK_OFF = c("#262626"); SWITCH_TRACK_ON = PRIMARY;
            SWITCH_THUMB = Color.WHITE;
        }
    }
    private static int c(String hex) { return Color.parseColor(hex); }

    /** Read the persisted theme choice and apply it. */
    public static void load(Context ctx) {
        try {
            apply(ctx.getSharedPreferences("kat_theme", Context.MODE_PRIVATE)
                .getBoolean("light", false));
        } catch (Throwable ignored) { apply(false); }
    }
    /** Flip, persist, apply. Caller recreates UI to re-read tokens. */
    public static boolean toggle(Context ctx) {
        boolean next = !light;
        try {
            ctx.getSharedPreferences("kat_theme", Context.MODE_PRIVATE)
                .edit().putBoolean("light", next).apply();
        } catch (Throwable ignored) {}
        apply(next);
        return next;
    }

    // ---------- radius scale ----------
    public static final int RADIUS_XS = 6;
    public static final int RADIUS_SM = 8;
    public static final int RADIUS_MD = 10;
    public static final int RADIUS_LG = 12;
    public static final int RADIUS_XL = 16;
    public static final int RADIUS_2XL = 22;
    public static final int RADIUS_FULL = 999;

    // ---------- spacing scale (4dp base) ----------
    public static final int SPACE_1 = 4;
    public static final int SPACE_2 = 8;
    public static final int SPACE_3 = 12;
    public static final int SPACE_4 = 16;
    public static final int SPACE_5 = 20;
    public static final int SPACE_6 = 24;
    public static final int SPACE_8 = 32;

    // ---------- type scale ----------
    public static final float TEXT_XS = 12f;
    public static final float TEXT_SM = 14f;
    public static final float TEXT_BASE = 16f;
    public static final float TEXT_LG = 18f;
    public static final float TEXT_XL = 20f;
    public static final float TEXT_2XL = 24f;
    public static final float TEXT_3XL = 30f;
    public static final float TEXT_DISPLAY = 32f;

    // ---------- component dimensions ----------
    public static final int BUTTON_HEIGHT_SM = 36;
    public static final int BUTTON_HEIGHT = 40;
    public static final int BUTTON_HEIGHT_LG = 48;
    public static final int INPUT_HEIGHT = 48;
    public static final int ROW_MIN_HEIGHT = 58;

    public enum Variant {
        DEFAULT,
        SECONDARY,
        OUTLINE,
        GHOST,
        DESTRUCTIVE,
        SUCCESS,
        WARNING
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int hairline(Context context) {
        return Math.max(1, dp(context, 1) / 2);
    }

    /** Solid token surface with the standard 1px-style border. */
    public static GradientDrawable surface(Context context, int fill,
                                           int radiusDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radiusDp));
        if (strokeColor != Color.TRANSPARENT) {
            drawable.setStroke(hairline(context), strokeColor);
        }
        return drawable;
    }

    public static GradientDrawable surface(Context context, int fill, int radiusDp) {
        return surface(context, fill, radiusDp, BORDER);
    }

    /** Prism glass treatment used for cards, tiles and grouped lists. */
    public static GradientDrawable cardGradient(Context context, int radiusDp) {
        return surface(context, CARD, radiusDp, BORDER);
    }

    public static GradientDrawable card(Context context) {
        return cardGradient(context, RADIUS_LG);
    }

    public static GradientDrawable popover(Context context, int radiusDp) {
        return surface(context, POPOVER, radiusDp, BORDER);
    }

    /** Canvas with the faint violet Prism glow at the top. */
    public static GradientDrawable canvas(Context context) {
        return surface(context, BACKGROUND, 0, Color.TRANSPARENT);
    }

    /**
     * Button variants mirroring shadcn/ui: default, secondary, outline,
     * ghost and destructive. Success/warning are KatBridge status extensions.
     */
    public static GradientDrawable buttonBackground(Context context, Variant variant) {
        switch (variant) {
            case DEFAULT:
            case SUCCESS:
                return surface(context, PRIMARY, RADIUS_MD, Color.TRANSPARENT);
            case SECONDARY:
                return surface(context, SECONDARY, RADIUS_MD, BORDER);
            case OUTLINE:
                return surface(context, SECONDARY, RADIUS_MD, INPUT);
            case GHOST:
                return surface(context, Color.TRANSPARENT, RADIUS_MD,
                    Color.TRANSPARENT);
            case DESTRUCTIVE:
                return surface(context, Color.argb(34, 255, 69, 58),
                    RADIUS_MD, Color.argb(90, 255, 69, 58));
            case WARNING:
                return surface(context, Color.argb(34, 255, 159, 10),
                    RADIUS_MD, Color.argb(90, 255, 159, 10));
            default:
                return card(context);
        }
    }

    public static int buttonForeground(Variant variant) {
        switch (variant) {
            case DEFAULT:
            case SUCCESS:
                return PRIMARY_FOREGROUND;
            case DESTRUCTIVE:
                return DESTRUCTIVE;
            case WARNING:
                return WARNING;
            case SECONDARY:
            case OUTLINE:
            case GHOST:
            default:
                return FOREGROUND;
        }
    }

    /** Badge surfaces use the same variants at a compact full radius. */
    public static GradientDrawable badgeBackground(Context context, Variant variant) {
        switch (variant) {
            case DEFAULT:
                return surface(context, PRIMARY, RADIUS_FULL, Color.TRANSPARENT);
            case SECONDARY:
                return surface(context, SECONDARY, RADIUS_FULL, BORDER);
            case OUTLINE:
                return surface(context, Color.TRANSPARENT, RADIUS_FULL, INPUT);
            case DESTRUCTIVE:
                return surface(context, Color.argb(34, 255, 69, 58),
                    RADIUS_FULL, Color.argb(80, 255, 69, 58));
            case SUCCESS:
                return surface(context, Color.argb(38, 48, 209, 88),
                    RADIUS_FULL, Color.argb(80, 48, 209, 88));
            case WARNING:
                return surface(context, Color.argb(34, 255, 159, 10),
                    RADIUS_FULL, Color.argb(80, 255, 159, 10));
            case GHOST:
            default:
                return surface(context, MUTED, RADIUS_FULL, BORDER);
        }
    }

    public static int badgeForeground(Variant variant) {
        switch (variant) {
            case DEFAULT:
                return PRIMARY_FOREGROUND;
            case DESTRUCTIVE:
                return DESTRUCTIVE;
            case SUCCESS:
                return SUCCESS;
            case WARNING:
                return WARNING;
            case SECONDARY:
            case OUTLINE:
            case GHOST:
            default:
                return FOREGROUND;
        }
    }

    public static void styleBadge(TextView badge, Variant variant) {
        Context context = badge.getContext();
        badge.setTextSize(TEXT_XS + 1f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setTextColor(badgeForeground(variant));
        badge.setBackground(badgeBackground(context, variant));
        badge.setPadding(dp(context, 10), dp(context, 4),
            dp(context, 10), dp(context, 4));
        badge.setIncludeFontPadding(false);
    }

    /** Input recipe: background surface, input border, violet focus ring. */
    public static GradientDrawable inputBackground(Context context, boolean focused) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(BACKGROUND);
        drawable.setCornerRadius(dp(context, RADIUS_LG));
        drawable.setStroke(focused ? Math.max(1, dp(context, 1)) : hairline(context),
            focused ? RING : INPUT);
        return drawable;
    }

    public static void styleInput(EditText input) {
        Context context = input.getContext();
        input.setTextColor(FOREGROUND);
        input.setHintTextColor(MUTED_FOREGROUND);
        input.setTextSize(TEXT_BASE);
        input.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        input.setPadding(dp(context, SPACE_4), dp(context, SPACE_3),
            dp(context, SPACE_4), dp(context, SPACE_3));
        input.setMinHeight(dp(context, INPUT_HEIGHT));
        input.setBackground(inputBackground(context, input.hasFocus()));
        input.setOnFocusChangeListener((view, hasFocus) ->
            view.setBackground(inputBackground(context, hasFocus)));
    }

    /** Horizontal separator token. Callers may wrap it for inset layouts. */
    public static View separator(Context context) {
        View line = new View(context);
        line.setBackgroundColor(SEPARATOR_COLOR);
        line.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, hairline(context)));
        return line;
    }

    /**
     * Finishes a native AlertDialog as a shadcn-style dialog: popover surface,
     * large radius, border, foreground text and primary/secondary actions.
     * Call immediately after show().
     */
    public static void styleDialog(AlertDialog dialog) {
        if (dialog == null) return;
        Context context = dialog.getContext();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(popover(context, RADIUS_2XL));
        }
        // XML dialog theme is dark; recolour title/message for light.
        try {
            android.view.View title = dialog.findViewById(
                context.getResources().getIdentifier(
                    "alertTitle", "id", "android"));
            if (title instanceof TextView)
                ((TextView) title).setTextColor(FOREGROUND);
            android.view.View msg = dialog.findViewById(android.R.id.message);
            if (msg instanceof TextView)
                ((TextView) msg).setTextColor(MUTED_FOREGROUND);
        } catch (Throwable ignored) {}
        styleDialogButton(dialog.getButton(AlertDialog.BUTTON_POSITIVE), true);
        styleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEGATIVE), false);
        styleDialogButton(dialog.getButton(AlertDialog.BUTTON_NEUTRAL), false);
    }

    private static void styleDialogButton(Button button, boolean primary) {
        if (button == null) return;
        button.setTextColor(primary ? PRIMARY_SOFT : MUTED_FOREGROUND);
        button.setTextSize(TEXT_SM);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
    }
}
