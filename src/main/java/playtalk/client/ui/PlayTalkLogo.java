package playtalk.client.ui;

import javax.swing.Icon;
import javax.swing.JLabel;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

/** 소프트 픽셀 워드마크. 한 행의 비트가 왼쪽부터 한 칸씩 대응한다. */
record PlayTalkLogo(int size) implements Icon {
    private static final int[] P = {30,17,17,30,16,16,16};
    private static final int[] L = {6,2,2,2,2,2,7};
    private static final int[] A = {0,0,14,1,15,17,15};
    private static final int[] Y = {0,0,17,17,17,15,1,14};
    private static final int[] T = {31,4,4,4,4,4,4};
    private static final int[] K = {16,16,18,20,24,20,18};
    private static final int[][] WORD = {P,L,A,Y,T,A,L,K};

    static JLabel label(int size) {
        JLabel label = new JLabel(new PlayTalkLogo(size));
        label.getAccessibleContext().setAccessibleName("PlayTalk");
        return label;
    }

    public int getIconWidth() { return size + size / 4 + (int) Math.ceil(45.2 * size / 11); }
    public int getIconHeight() { return size; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
        new PlayTalkIcon(size).paintIcon(c, g, x, y);
        Graphics2D a = (Graphics2D) g.create();
        a.translate(x + size + size / 4, y + size / 10.0);
        a.scale(size / 11.0, size / 11.0);
        a.setColor(Theme.TEXT);
        a.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (int[] letter : WORD) {
            int width = letter == L ? 3 : 5;
            for (int row = 0; row < letter.length; row++) {
                for (int col = 0; col < width; col++) {
                    if ((letter[row] & (1 << (width - col - 1))) != 0) {
                        a.fill(new RoundRectangle2D.Double(col, row, 1.36, 1.36, .64, .64));
                    }
                }
            }
            a.translate(width + 1.25, 0);
        }
        a.dispose();
    }
}
