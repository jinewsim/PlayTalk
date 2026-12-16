package playtalk.client.game;

import playtalk.client.ui.Dialogs;
import playtalk.client.ui.Theme;
import playtalk.client.ui.components.FlatButton;
import playtalk.client.ui.components.RoundedPanel;
import playtalk.common.Message;
import playtalk.common.MessageType;
import playtalk.common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.FlowLayout;

/**
 * 모든 게임 창의 공통 틀: 제목/참가자 헤더, 가운데 게임 화면, 아래 상태줄과 결과 배너.
 *
 * <p>새 게임 창은 이 클래스를 상속해 {@link #onStart}, {@link #onState}만 구현하면 된다.
 * 승패 판정은 서버가 하므로 창은 받은 상태를 그리기만 한다.
 *
 * <p>오른쪽에는 참가자끼리 쓰는 게임 채팅이 붙는다. 관전 중({@link GameSessionInfo#spectator()})이면
 * 채팅은 볼 수만 있고, 게임 창은 입력을 보내지 않아야 한다. 관전자는 GAME_START에 게임별 "지금 상태"가 더 들어 있다.
 */
public abstract class GameWindow extends JDialog {

    protected final GameSessionInfo session;
    /** 하위 클래스가 게임 화면을 넣는 곳 */
    protected final JPanel content = new JPanel(new BorderLayout());
    private final JLabel statusLabel = new JLabel(" ", SwingConstants.CENTER);
    private final RoundedPanel resultBanner = new RoundedPanel(new BorderLayout(), Theme.SURFACE_LOW, 10);
    private final JLabel summaryLabel = new JLabel("", SwingConstants.CENTER);
    private final JLabel resultLabel = new JLabel("", SwingConstants.CENTER);
    private final FlatButton closeButton = new FlatButton("기권하고 나가기", FlatButton.Style.GHOST);
    private final FlatButton rematchButton = new FlatButton("재대결", FlatButton.Style.PRIMARY);
    private final FlatButton statsButton = new FlatButton("전적 보기", FlatButton.Style.GHOST);
    private Runnable onShowStats = () -> { };
    private boolean ended;
    private final GameChatPanel chat;
    private final JLabel spectatorLabel = new JLabel(" ");

    protected GameWindow(JFrame owner, GameSessionInfo session, int width, int height) {
        super(owner, "PlayTalk - " + session.type().displayName(), false);
        this.session = session;
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                requestClose();
            }

            @Override
            public void windowClosed(WindowEvent e) {
                // 끝난 게임의 창을 닫으면(닫기 버튼, 새 게임 시작 등 어떤 경로든) 그 게임 채팅에서 빠진다고 서버에 알린다
                if (!ended) return;
                session.send(Message.of(session.spectator() ? MessageType.GAME_SPECTATE_LEAVE : MessageType.GAME_LEAVE)
                        .put("sessionId", session.sessionId()));
            }
        });

        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.SURFACE);
        root.setBorder(Theme.padding(18, 20));

        JLabel title = new JLabel(session.type().displayName());
        title.setFont(Theme.bold(20));
        title.setForeground(Theme.TEXT);
        if (session.spectator()) {
            title.setText(session.type().displayName() + "  ·  관전 중");
        }
        spectatorLabel.setFont(Theme.font(12));
        spectatorLabel.setForeground(Theme.TEXT_SUBTLE);
        JPanel header = new JPanel(new BorderLayout(0, 2));
        header.setOpaque(false);
        header.add(title, BorderLayout.NORTH);
        header.add(playerNames(session.players()), BorderLayout.CENTER);
        header.add(spectatorLabel, BorderLayout.SOUTH);

        content.setOpaque(false);

        statusLabel.setFont(Theme.bold(14));
        statusLabel.setForeground(Theme.PRIMARY_DARK);
        resultLabel.setFont(Theme.pixel(24));
        summaryLabel.setFont(Theme.font(13));
        resultBanner.setBorder(Theme.padding(10, 12));
        resultBanner.add(resultLabel, BorderLayout.NORTH);
        resultBanner.add(summaryLabel, BorderLayout.CENTER);
        resultBanner.setVisible(false);
        rematchButton.setVisible(false);
        rematchButton.addActionListener(e -> requestRematch());
        statsButton.setVisible(false);
        statsButton.addActionListener(e -> onShowStats.run());
        closeButton.addActionListener(e -> requestClose());
        if (session.spectator()) closeButton.setText("관전 그만하기");

        JPanel footer = new JPanel(new BorderLayout(0, 8));
        footer.setOpaque(false);
        footer.add(statusLabel, BorderLayout.NORTH);
        footer.add(resultBanner, BorderLayout.CENTER);
        JPanel statsHolder = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        statsHolder.setOpaque(false);
        statsHolder.add(statsButton);

        JPanel closeRow = new JPanel(new BorderLayout());
        closeRow.setOpaque(false);
        closeRow.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        closeRow.add(rematchButton, BorderLayout.WEST);
        closeRow.add(statsHolder, BorderLayout.CENTER);
        closeRow.add(closeButton, BorderLayout.EAST);
        footer.add(closeRow, BorderLayout.SOUTH);

        root.add(header, BorderLayout.NORTH);
        root.add(content, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);

        // 오른쪽: 게임 채팅
        chat = new GameChatPanel(session.myNickname(), session.spectator(), text -> session.send(
                Message.of(MessageType.GAME_CHAT).put("sessionId", session.sessionId()).put("text", text)));
        JPanel outer = new JPanel(new BorderLayout(16, 0));
        outer.setBackground(Theme.SURFACE);
        outer.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 16));
        outer.add(root, BorderLayout.CENTER);
        JPanel chatHolder = new JPanel(new BorderLayout());
        chatHolder.setOpaque(false);
        chatHolder.setBorder(BorderFactory.createEmptyBorder(18, 0, 18, 0));
        chatHolder.add(chat);
        outer.add(chatHolder, BorderLayout.EAST);
        setContentPane(outer);
        setSize(width + GameChatPanel.WIDTH + 32, height);
        setLocationRelativeTo(owner);
    }

    /** 참가자 명단: 2명이면 "A vs B" 한 줄, 3명 이상이면 두 줄의 길이가 비슷하도록 나눈다 */
    private static JPanel playerNames(java.util.List<String> names) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (names.size() <= 2) {
            lines.add(String.join("  vs  ", names));
        } else {
            java.awt.FontMetrics fm = new JLabel().getFontMetrics(Theme.font(13));
            int best = Integer.MAX_VALUE;
            for (int i = 1; i < names.size(); i++) {
                String first = String.join("  ·  ", names.subList(0, i));
                String second = String.join("  ·  ", names.subList(i, names.size()));
                int width = Math.max(fm.stringWidth(first), fm.stringWidth(second));
                if (width < best) {
                    best = width;
                    lines = java.util.List.of(first, second);
                }
            }
        }
        JPanel panel = new JPanel(new java.awt.GridLayout(0, 1, 0, 1));
        panel.setOpaque(false);
        for (String line : lines) {
            JLabel label = new JLabel(line);
            label.setFont(Theme.font(13));
            label.setForeground(Theme.TEXT_SUBTLE);
            label.setToolTipText(String.join(", ", names)); // 닉네임이 길어 잘려도 전체를 볼 수 있게
            panel.add(label);
        }
        return panel;
    }

    /** 결과 배너가 생기면서 게임 화면이 눌리지 않도록, 모자란 만큼 창을 늘린다 */
    private void growToFit() {
        validate();
        // HTML 문구는 실제 폭에서 몇 줄이 되는지 계산해야 높이를 알 수 있다
        Object html = summaryLabel.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey);
        if (html instanceof javax.swing.text.View view && summaryLabel.getWidth() > 0) {
            view.setSize(summaryLabel.getWidth(), 0);
            int height = (int) Math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS));
            summaryLabel.setPreferredSize(new java.awt.Dimension(summaryLabel.getWidth(), height));
            summaryLabel.revalidate();
            validate();
        }
        int missing = content.getPreferredSize().height - content.getHeight();
        if (missing > 0) {
            setSize(getWidth(), getHeight() + missing);
            validate();
        }
    }

    /** 관전 중인지 (그러면 게임 입력을 보내지 않는다) */
    protected boolean isSpectator() {
        return session.spectator();
    }

    /** GAME_CHAT 수신 */
    public void onChat(Message msg) {
        if (msg.getBoolean("notice")) { // 끝난 게임에서 누가 창을 닫고 나감
            chat.appendNotice(msg.get("text"));
            if (!msg.getBoolean("open") && !session.spectator()) chat.disableInput("대화할 상대가 모두 나갔어요");
            return;
        }
        chat.append(msg.get("from"), msg.get("text"), msg.get("time"));
    }

    /** GAME_SPECTATORS 수신: 머리글에 관전자를 보여 주고, 새로 온 사람/나간 사람을 채팅에 알린다 */
    public void onSpectators(java.util.List<String> names) {
        for (String n : names) {
            if (!spectators.contains(n) && !n.equals(session.myNickname())) chat.appendNotice(n + " 님이 관전을 시작했어요.");
        }
        for (String n : spectators) {
            if (!names.contains(n) && !n.equals(session.myNickname())) chat.appendNotice(n + " 님이 관전을 그만뒀어요.");
        }
        spectators = new java.util.ArrayList<>(names);
        spectatorLabel.setText(names.isEmpty() ? " " : "관전 " + names.size() + "명: " + String.join(", ", names));
    }

    private java.util.List<String> spectators = new java.util.ArrayList<>();

    /** GAME_START 수신 (창이 열린 직후) */
    public abstract void onStart(Message start);

    /** GAME_STATE 수신 */
    public abstract void onState(Message state);

    /** 게임이 끝났을 때 입력을 막는 등 추가 처리 */
    protected void onGameEnded() {
    }

    /** GAME_END 수신: 결과 배너 표시 */
    public final void onEnd(Message end) {
        ended = true;
        chat.gameEnded(session.spectator());
        if (!session.spectator() && !end.getBoolean("chatOpen")) chat.disableInput("대화할 상대가 모두 나갔어요");
        String myOutcome = session.spectator() ? "" : Protocol.OUTCOME_DRAW;
        for (String[] r : end.getTable("results")) {
            if (r[0].equals(session.myNickname())) myOutcome = r[1];
        }
        String head;
        Color bg;
        Color fg;
        switch (myOutcome) {
            case "" -> { // 관전자: 승패 대신 "게임 종료"
                head = "게임 종료";
                bg = Theme.SURFACE_MID;
                fg = Theme.TEXT;
            }
            case Protocol.OUTCOME_WIN -> {
                head = "승리!";
                bg = Theme.PRIMARY_SOFT;
                fg = Theme.PRIMARY_DARK;
            }
            case Protocol.OUTCOME_LOSS -> {
                head = "패배";
                bg = Theme.ERROR_SOFT;
                fg = Theme.ERROR;
            }
            default -> {
                head = "무승부";
                bg = Theme.SURFACE_MID;
                fg = Theme.TEXT_MUTED;
            }
        }
        resultBanner.setBackground(bg);
        resultLabel.setForeground(fg);
        resultLabel.setText(head);
        summaryLabel.setForeground(fg);
        summaryLabel.setText("<html><center>" + escape(end.get("summary")) + "</center></html>");
        resultBanner.setVisible(true);
        // 재대결 안내가 표시될 때 게임 버튼이 밀리지 않도록 한 줄을 유지한다.
        setStatus(" ");
        rematchButton.setVisible(!session.spectator());
        statsButton.setVisible(true);
        closeButton.setText("닫기");
        closeButton.setStyle(FlatButton.Style.PRIMARY);
        onGameEnded();
        growToFit();
        revalidate();
        repaint();
    }

    public boolean isEnded() {
        return ended;
    }

    protected void setStatus(String text) {
        statusLabel.setForeground(Theme.PRIMARY_DARK);
        statusLabel.setText(text);
    }

    public void showError(String text) {
        statusLabel.setForeground(Theme.ERROR);
        statusLabel.setText(text);
    }
    private void requestRematch() {
        if (session.type().isOneOnOne()) {
            for (String opponent : session.opponents()) {
                session.send(Message.of(MessageType.GAME_INVITE)
                        .put("target", opponent).put("game", session.type().name()));
                setStatus(opponent + " 님에게 재대결을 신청했어요");
            }
        } else {
            // 다인용: 같은 게임의 대기실을 다시 연다
            session.send(Message.of(MessageType.LOBBY_OPEN)
                    .put("game", session.type().name()).put("roomId", session.roomId()));
            setStatus("[" + session.type().displayName() + "] 대기실 열기를 요청했습니다...");
        }
    }
    public void setOnShowStats(Runnable onShowStats) {
        this.onShowStats = onShowStats;
    }

    private void requestClose() {
        if (!ended && session.spectator()) {
            session.send(Message.of(MessageType.GAME_SPECTATE_LEAVE).put("sessionId", session.sessionId()));
        } else if (!ended) {
            if (!Dialogs.confirm(this, Dialogs.Kind.WARNING, "게임을 나갈까요?",
                    "지금 나가면 기권으로 패배가 기록돼요.", "나가기")) return;
            session.send(Message.of(MessageType.GAME_LEAVE).put("sessionId", session.sessionId()));
        }
        dispose();
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
