package playtalk.client.ui;

import javax.swing.BorderFactory;
import javax.swing.UIManager;
import javax.swing.border.Border;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * 색상, 글꼴 등 디자인 값 모음 (Stitch 프로토타입 기준).
 * Figma/Stitch 디자인이 바뀌면 이 파일만 수정하면 된다.
 */
public final class Theme {

    private Theme() {
    }

    // ---------------------------------------------------------------- colors
    private static boolean dark = true;

    private static Path settings() {
        return Path.of(System.getProperty("user.home"), ".playtalk", "theme");
    }

    // Swing 컴포넌트와 채팅 문서에 이미 전달한 색도 다시 그릴 때 현재 테마를 따른다.
    private static Color pair(int light, int night) {
        return new Color(light) {
            @Override public int getRGB() {
                return 0xff000000 | (dark ? night : light);
            }
        };
    }

    public static boolean isDark() { return dark; }

    static void toggle() {
        dark = !dark;
        try {
            Files.createDirectories(settings().getParent());
            Files.writeString(settings(), dark ? "dark" : "light");
        } catch (IOException | SecurityException ignored) {
            // 설정 저장이 제한된 환경에서도 현재 세션에는 적용한다.
        }
        for (java.awt.Window w : java.awt.Window.getWindows()) {
            if (w.isDisplayable()) w.repaint();
        }
    }

    public static final Color PRIMARY = pair(0x405ADD, 0x6954E5);
    public static final Color PRIMARY_DARK = pair(0x364FC9, 0xBCB5FF);
    public static final Color ROOM_HOVER = pair(0xCADBFF, 0x51487A);
    public static final Color WHISPER = pair(0x8027A6, 0xE5ADFF);
    public static final Color WHISPER_SOFT = pair(0xF4E3FF, 0x502C60);
    public static final Color PRIMARY_SOFT = pair(0xE6EBFF, 0x39345B);
    public static final Color TITLE_BAR = pair(0xECF0FA, 0x14151C);
    public static final Color TITLE_TEXT = pair(0x202944, 0xF4F4FF);
    public static final Color TITLE_MUTED = pair(0x596583, 0xB1B4C6);
    public static final Color BACKGROUND = pair(0xF3F5FB, 0x17181F);
    public static final Color SURFACE = pair(0xFFFFFF, 0x202129);
    public static final Color SURFACE_LOW = pair(0xF3F5FB, 0x2A2C37);
    public static final Color SURFACE_MID = pair(0xE7ECFA, 0x343745);
    public static final Color SURFACE_HIGH = pair(0xDCE4FF, 0x413C68);
    public static final Color TEXT = pair(0x1D2542, 0xF5F5FC);
    public static final Color TEXT_MUTED = pair(0x414D69, 0xD5D6E4);
    public static final Color TEXT_SUBTLE = pair(0x596583, 0xB1B4C6);
    public static final Color BORDER = pair(0xB9C2D9, 0x55586C);
    public static final Color BORDER_SOFT = pair(0xDDE3F0, 0x393B48);
    public static final Color SUCCESS = pair(0x007755, 0x58DBAA);
    public static final Color SUCCESS_SOFT = pair(0xD4F9EC, 0x173F37);
    public static final Color WARNING = pair(0x995400, 0xFFCA75);
    public static final Color WARNING_SOFT = pair(0xFEF3C7, 0x483524);
    public static final Color ERROR = pair(0xB22440, 0xFF8E9E);
    public static final Color ERROR_SOFT = pair(0xFFE3E8, 0x512936);

    /** 아바타 배경색 (닉네임별로 고정) */
    private static final Color[] AVATAR_COLORS = {
            new Color(0x2563EB), new Color(0x007D55), new Color(0x7C3AED),
            new Color(0xDB2777), new Color(0xD97706), new Color(0x0891B2), new Color(0x565E74)};

    public static Color avatarColor(String nickname) {
        return AVATAR_COLORS[Math.floorMod(nickname.hashCode(), AVATAR_COLORS.length)];
    }

    // ---------------------------------------------------------------- fonts
    private static final String FONT_FAMILY = pickFontFamily(
            "Pretendard", "Malgun Gothic", "맑은 고딕", "Apple SD Gothic Neo", "NanumGothic", "Noto Sans CJK KR");

    private static final Font REGULAR = loadFont("Pretendard-Regular", new Font(FONT_FAMILY, Font.PLAIN, 14));
    private static final Font BOLD = loadFont("Pretendard-Bold", new Font(FONT_FAMILY, Font.BOLD, 14));
    private static final Font SEMIBOLD = loadFont("Pretendard-SemiBold", BOLD);
    private static final Font PIXEL = loadFont("Galmuri11-Bold", BOLD);

    private static Font loadFont(String name, Font fallback) {
        try (var in = Theme.class.getResourceAsStream("/fonts/" + name + ".ttf")) {
            if (in == null) return fallback;
            Font font = Font.createFont(Font.TRUETYPE_FONT, in);
            // StyledDocument와 HTML 레이블도 글꼴 이름으로 찾을 수 있게 한다.
            GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(font);
            return font;
        } catch (IOException | java.awt.FontFormatException | SecurityException e) {
            return fallback;
        }
    }

    public static Font semibold(int size) {
        return SEMIBOLD.deriveFont((float) size);
    }

    public static Font pixel(int size) {
        return PIXEL.deriveFont((float) size);
    }

    public static Font font(int size) {
        return REGULAR.deriveFont((float) size);
    }

    public static Font bold(int size) {
        return BOLD.deriveFont((float) size);
    }

    private static String pickFontFamily(String... candidates) {
        List<String> available = Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        for (String c : candidates) {
            if (available.contains(c)) return c;
        }
        return Font.DIALOG;
    }

    // ---------------------------------------------------------------- helpers
    public static Border padding(int v, int h) {
        return BorderFactory.createEmptyBorder(v, h, v, h);
    }

    /** 앱 시작 시 한 번 호출: 기본 Swing 컴포넌트 글꼴/색 통일 */
    public static void install() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        try {
            dark = !Files.exists(settings()) || !"light".equals(Files.readString(settings()).trim());
        } catch (IOException | SecurityException ignored) {
            dark = true;
        }
        Font base = font(14);
        for (String key : new String[]{"Label.font", "Button.font", "TextField.font", "TextArea.font",
                "TextPane.font", "List.font", "ComboBox.font", "Spinner.font", "OptionPane.messageFont",
                "OptionPane.buttonFont", "Table.font", "TableHeader.font", "CheckBox.font", "RadioButton.font",
                "ToolTip.font", "PasswordField.font", "TitledBorder.font", "ProgressBar.font"}) {
            UIManager.put(key, base);
        }
        for (String type : List.of("Label", "CheckBox", "RadioButton", "Button", "ComboBox",
                "TextField", "FormattedTextField", "PasswordField", "TextPane", "TextArea",
                "List", "Table", "TableHeader", "ToolTip", "Viewport", "ScrollPane", "TabbedPane")) {
            UIManager.put(type + ".background", SURFACE);
            UIManager.put(type + ".foreground", TEXT);
            UIManager.put(type + ".caretForeground", TEXT);
            UIManager.put(type + ".selectionBackground", PRIMARY_SOFT);
            UIManager.put(type + ".selectionForeground", TEXT);
        }
        UIManager.put("OptionPane.messageForeground", TEXT);
        UIManager.put("TabbedPane.selected", SURFACE_HIGH);
        UIManager.put("Button.disabledText", TEXT_SUBTLE);
        UIManager.put("ScrollBarUI", ThemedScrollBarUI.class.getName());
        UIManager.put("ScrollBar.thumb", BORDER);
        UIManager.put("ScrollBar.track", BACKGROUND);
        UIManager.put("OptionPane.background", SURFACE);
        UIManager.put("Panel.background", SURFACE);
        UIManager.put("Button.focus", new Color(0, 0, 0, 0));
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ProgressBar.foreground", PRIMARY);
        UIManager.put("ProgressBar.background", SURFACE_HIGH);
        UIManager.put("ProgressBar.border", BorderFactory.createEmptyBorder());

        // 팝업 메뉴 (계정 메뉴, 우클릭 메뉴): 흰 카드 + 연한 테두리, 항목은 여백 있게, 마우스 올리면 연파랑
        UIManager.put("PopupMenu.background", SURFACE);
        UIManager.put("PopupMenu.border", BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER_SOFT, 1), BorderFactory.createEmptyBorder(6, 0, 6, 0)));
        UIManager.put("MenuItem.background", SURFACE);
        UIManager.put("MenuItem.foreground", TEXT);
        UIManager.put("MenuItem.selectionBackground", SURFACE_MID);
        UIManager.put("MenuItem.selectionForeground", PRIMARY_DARK);
        UIManager.put("MenuItem.font", bold(13));
        UIManager.put("MenuItem.border", BorderFactory.createEmptyBorder(8, 14, 8, 24));
        UIManager.put("MenuItem.borderPainted", Boolean.FALSE);
        UIManager.put("PopupMenuSeparator.foreground", BORDER_SOFT);
        UIManager.put("PopupMenuSeparator.background", SURFACE);
        UIManager.put("Separator.foreground", BORDER_SOFT);
        UIManager.put("Separator.background", SURFACE);
    }
}
