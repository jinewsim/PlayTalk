package playtalk.client.game;

import playtalk.client.ui.Theme;
import playtalk.client.ui.components.FlatButton;
import playtalk.client.ui.components.RoundedPanel;
import playtalk.common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.util.function.Consumer;

/**
 * 게임 창 오른쪽의 채팅. 게임 참가자끼리 말을 주고받고, 관전자는 볼 수만 있다.
 * 채팅방 채팅과는 따로이며, 게임이 끝난 뒤에도 창이 열려 있는 동안은 참가자끼리 계속 대화할 수 있다.
 */
public class GameChatPanel extends JPanel {

    public static final int WIDTH = 250;

    private final String me;
    private final JTextPane log = new JTextPane();
    private final JTextField input = new JTextField();
    private final FlatButton send = new FlatButton("보내기");
    private final JLabel hint = new JLabel(" ");
    private final Consumer<String> onSend;

    public GameChatPanel(String me, boolean spectator, Consumer<String> onSend) {
        super(new BorderLayout(0, 8));
        this.me = me;
        this.onSend = onSend;
        setOpaque(false);
        setPreferredSize(new Dimension(WIDTH, 0));

        JLabel title = new JLabel(spectator ? "게임 채팅 (보기만)" : "게임 채팅");
        title.setFont(Theme.bold(13));
        title.setForeground(Theme.TEXT_SUBTLE);

        log.setEditable(false);
        log.setFocusable(false);
        log.setBackground(Theme.SURFACE_LOW);
        log.setBorder(Theme.padding(8, 8));
        JScrollPane scroll = new JScrollPane(log);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER_SOFT));
        scroll.getViewport().setBackground(Theme.SURFACE_LOW);

        input.setFont(Theme.font(13));
        input.setBorder(Theme.padding(6, 8));
        input.setOpaque(false);
        ((AbstractDocument) input.getDocument()).setDocumentFilter(new LengthLimit(Protocol.GAME_CHAT_MAX_LENGTH));
        input.addActionListener(e -> submit());
        send.setFont(Theme.bold(12));
        send.setBorder(Theme.padding(6, 10));
        send.addActionListener(e -> submit());

        RoundedPanel field = new RoundedPanel(new BorderLayout(4, 0), Theme.SURFACE, 10);
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER_SOFT), Theme.padding(2, 2)));
        field.add(input, BorderLayout.CENTER);
        field.add(send, BorderLayout.EAST);

        hint.setFont(Theme.font(11));
        hint.setForeground(Theme.TEXT_SUBTLE);

        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.setOpaque(false);
        bottom.add(field, BorderLayout.CENTER);
        bottom.add(hint, BorderLayout.SOUTH);

        add(title, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        if (spectator) disableInput("관전 중에는 채팅을 볼 수만 있어요");
        else hint.setText("게임 참가자끼리만 보이는 채팅이에요");
    }

    private void submit() {
        String text = input.getText().strip();
        if (text.isEmpty() || !input.isEnabled()) return;
        onSend.accept(text);
        input.setText("");
    }

    /** GAME_CHAT 수신 */
    public void append(String from, String text, String time) {
        boolean mine = from.equals(me);
        StyledDocument doc = log.getStyledDocument();
        int start = doc.getLength();
        // 내가 보낸 말은 오른쪽, 남이 보낸 말은 왼쪽
        appendText(mine ? time + "  " : from, mine ? plain(Theme.TEXT_SUBTLE, 10) : bold(Theme.avatarColor(from)));
        appendText(mine ? "나\n" : "  " + time + "\n", mine ? bold(Theme.PRIMARY_DARK) : plain(Theme.TEXT_SUBTLE, 10));
        appendText(text + "\n\n", plain(Theme.TEXT, 13));
        SimpleAttributeSet align = new SimpleAttributeSet();
        StyleConstants.setAlignment(align, mine ? StyleConstants.ALIGN_RIGHT : StyleConstants.ALIGN_LEFT);
        doc.setParagraphAttributes(start, doc.getLength() - start, align, false);
    }

    /** 누가 관전하러 왔다 같은 안내 */
    public void appendNotice(String text) {
        StyledDocument doc = log.getStyledDocument();
        int start = doc.getLength();
        appendText(text + "\n\n", plain(Theme.TEXT_SUBTLE, 11));
        SimpleAttributeSet align = new SimpleAttributeSet();
        StyleConstants.setAlignment(align, StyleConstants.ALIGN_CENTER);
        doc.setParagraphAttributes(start, doc.getLength() - start, align, false);
    }

    /** 게임이 끝났을 때: 참가자는 계속 대화할 수 있고, 관전자는 계속 보기만 한다 */
    public void gameEnded(boolean spectator) {
        if (!spectator) hint.setText("게임이 끝나도 이 창이 열려 있는 동안 대화할 수 있어요");
    }

    /** 게임이 끝났거나 관전자일 때: 입력을 막고 이유를 보여 준다 */
    public void disableInput(String reason) {
        input.setEnabled(false);
        send.setEnabled(false);
        hint.setText(reason);
    }

    private void appendText(String text, AttributeSet style) {
        StyledDocument doc = log.getStyledDocument();
        try {
            doc.insertString(doc.getLength(), text, style);
        } catch (BadLocationException ignored) {
        }
        SwingUtilities.invokeLater(() -> log.setCaretPosition(doc.getLength()));
    }

    private static AttributeSet bold(Color color) {
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setBold(a, true);
        StyleConstants.setFontSize(a, 12);
        StyleConstants.setFontFamily(a, Theme.font(12).getFamily());
        StyleConstants.setForeground(a, color);
        return a;
    }

    private static AttributeSet plain(Color color, int size) {
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setFontSize(a, size);
        StyleConstants.setFontFamily(a, Theme.font(size).getFamily());
        StyleConstants.setForeground(a, color);
        return a;
    }

    /** 입력 글자 수 제한 */
    private static final class LengthLimit extends DocumentFilter {
        private final int max;

        LengthLimit(int max) {
            this.max = max;
        }

        @Override
        public void insertString(FilterBypass fb, int offset, String text, AttributeSet attr) throws BadLocationException {
            replace(fb, offset, 0, text, attr);
        }

        @Override
        public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
            if (text == null) text = "";
            int room = max - (fb.getDocument().getLength() - length);
            if (room <= 0) return;
            super.replace(fb, offset, length, text.length() > room ? text.substring(0, room) : text, attrs);
        }
    }
}
