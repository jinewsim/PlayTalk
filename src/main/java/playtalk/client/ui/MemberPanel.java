package playtalk.client.ui;

import playtalk.client.ui.components.Avatar;
import playtalk.client.ui.components.FlatButton;
import playtalk.common.Message;
import playtalk.common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.Consumer;

/**
 * 오른쪽 사이드바 (디스코드의 멤버 목록 자리).
 * 위: 현재 방 참여자(상태, 1:1 대결 신청) / 아래: [친구 | 전체 접속자] 탭.
 */
public class MemberPanel extends JPanel {

    /** offline: 서버가 다시 켜진 뒤 아직 다시 접속하지 않은 참여자 (자리는 남아 있다) */
    public record Member(String nickname, boolean inGame, boolean owner, boolean offline) {
    }

    private final String myNickname;
    private final DefaultListModel<Member> members = new DefaultListModel<>();
    private final JList<Member> memberList = new JList<>(members);
    private final DefaultListModel<String> online = new DefaultListModel<>();
    private final JLabel memberTitle = sectionTitle("방 참여자");
    private final FlatButton challenge = new FlatButton("1:1 대결 신청");
    private final FlatButton friendTab = tabButton();
    private final FlatButton onlineTab = tabButton();
    private final CardLayout cards = new CardLayout();
    private final JPanel cardPanel = new JPanel(cards);
    private final FriendPanel friends;
    private int onlineCount;
    private int friendRequestCount;
    /** 게임 중인 참여자를 골랐을 때 아래 버튼이 "관전하기"로 바뀐다 */
    private Consumer<String> onSpectate = target -> { };
    private Consumer<String> onWhisper = target -> { };

    // 참여자 줄 오른쪽 버튼: [+ 친구 추가] [퇴출(방장만)]. 목록 셀 안에 직접 그리고, 클릭 위치로 눌렀는지 판단한다
    private static final int BUTTON_H = 24;
    private static final int ADD_W = 24;
    private static final int KICK_W = 28;
    private static final int BUTTON_GAP = 4;
    private static final int BUTTON_RIGHT_PAD = 4;
    private static final int NONE = 0;
    private static final int ADD = 1;
    private static final int KICK = 2;
    private int hoverIndex = -1;
    private int hoverButton = NONE;

    public MemberPanel(String myNickname, Consumer<String> onChallenge, Consumer<String> onKick, FriendPanel friends) {
        super(new GridLayout(2, 1, 0, 12));
        this.myNickname = myNickname;
        this.friends = friends;
        setBackground(Theme.SURFACE_LOW);
        setPreferredSize(new Dimension(230, 0));
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 1, 0, 0, Theme.BORDER_SOFT), Theme.padding(14, 12)));

        // ---- 방 참여자
        memberList.setCellRenderer(new MemberRenderer());
        memberList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        memberList.setBackground(Theme.SURFACE_LOW);
        memberList.setFixedCellHeight(48);
        memberList.addListSelectionListener(e -> updateChallengeButton());
        challenge.setEnabled(false);
        challenge.setToolTipText("목록에서 상대를 고른 뒤 누르세요");
        challenge.addActionListener(e -> {
            Member m = memberList.getSelectedValue();
            if (m == null) return;
            if (m.inGame()) onSpectate.accept(m.nickname());
            else onChallenge.accept(m.nickname());
        });
        // 게임 중인 사람을 두 번 누르면 바로 관전
        memberList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
                int idx = indexAt(e.getPoint());
                if (idx < 0 || buttonAt(idx, e.getPoint()) != NONE) return;
                Member m = members.get(idx);
                if (m.inGame() && !m.nickname().equals(myNickname)) onSpectate.accept(m.nickname());
            }
        });

        // 줄 오른쪽의 [+] [퇴출] 버튼: 마우스를 올리면 강조하고 설명을 보여 주며, 누르면 동작한다
        memberList.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                int idx = indexAt(e.getPoint());
                int button = idx < 0 ? NONE : buttonAt(idx, e.getPoint());
                if (idx != hoverIndex || button != hoverButton) {
                    hoverIndex = idx;
                    hoverButton = button;
                    memberList.repaint();
                }
                memberList.setCursor(Cursor.getPredefinedCursor(button == NONE ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
                String addTip = "친구 추가";
                if (button == ADD && idx >= 0 && friends.isFriendOrPending(members.get(idx).nickname())) {
                    addTip = "이미 친구이거나 요청 중이에요";
                }
                memberList.setToolTipText(button == ADD ? addTip : button == KICK ? "방에서 퇴출" : null);
            }
        });
        memberList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseExited(MouseEvent e) {
                hoverIndex = -1;
                hoverButton = NONE;
                memberList.repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                int idx = indexAt(e.getPoint());
                if (idx < 0) return;
                String nick = members.get(idx).nickname();
                int button = buttonAt(idx, e.getPoint());
                if (button == ADD) {
                    if (friends.isFriendOrPending(nick)) return; // 이미 친구이거나 요청 중
                    friends.requestFriend(nick);
                    // 결과 메시지가 친구 탭에 뜨므로 그 탭으로 보여 준다
                    cards.show(cardPanel, "friends");
                    selectTab(friendTab);
                } else if (button == KICK) {
                    onKick.accept(nick);
                }
            }
        });
        // 참여자 우클릭: 귓속말 (오프라인 참여자와 나 자신은 제외)
        JPopupMenu memberMenu = new JPopupMenu();
        JMenuItem memberWhisper = new JMenuItem("귓속말 보내기");
        memberMenu.add(memberWhisper);
        memberList.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (!e.isPopupTrigger() && !SwingUtilities.isRightMouseButton(e)) return;
                int idx = indexAt(e.getPoint());
                if (idx < 0) return;
                Member m = members.get(idx);
                if (m.nickname().equals(myNickname) || m.offline()) return;
                for (var l : memberWhisper.getActionListeners()) memberWhisper.removeActionListener(l);
                memberWhisper.addActionListener(a -> onWhisper.accept(m.nickname()));
                memberMenu.show(memberList, e.getX(), e.getY());
            }
        });
        // 친구가 되거나 요청이 오가면 + 버튼을 숨기거나 다시 보여 준다
        friends.setOnListChanged(memberList::repaint);

        JPanel roomSection = new JPanel(new BorderLayout(0, 6));
        roomSection.setOpaque(false);
        roomSection.add(memberTitle, BorderLayout.NORTH);
        roomSection.add(scroll(memberList), BorderLayout.CENTER);
        roomSection.add(challenge, BorderLayout.SOUTH);

        // ---- 전체 접속자
        JList<String> onlineList = new JList<>(online);
        onlineList.setBackground(Theme.SURFACE_LOW);
        onlineList.setFixedCellHeight(32);
        onlineList.setCellRenderer((list, nick, index, sel, focus) -> {
            JLabel l = new JLabel(nick + (nick.equals(myNickname) ? " (나)" : ""), new Avatar(nick, 22, Theme.SUCCESS), JLabel.LEFT);
            l.setIconTextGap(8);
            l.setFont(Theme.font(13));
            l.setForeground(Theme.TEXT_MUTED);
            l.setBorder(Theme.padding(2, 4));
            return l;
        });
        onlineList.setFocusable(false);
        onlineList.setToolTipText("우클릭: 귓속말, 친구 요청 보내기");
        JPopupMenu onlineMenu = new JPopupMenu();
        JMenuItem addFriend = new JMenuItem("친구 요청 보내기");
        JMenuItem whisper = new JMenuItem("귓속말 보내기");
        onlineMenu.add(whisper);
        onlineMenu.add(addFriend);
        onlineList.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (!e.isPopupTrigger() && !SwingUtilities.isRightMouseButton(e)) return;
                int idx = onlineList.locationToIndex(e.getPoint());
                if (idx < 0 || !onlineList.getCellBounds(idx, idx).contains(e.getPoint())) return;
                String nick = online.get(idx);
                if (nick.equals(myNickname)) return;
                for (var l : addFriend.getActionListeners()) addFriend.removeActionListener(l);
                addFriend.addActionListener(a -> friends.requestFriend(nick));
                for (var l : whisper.getActionListeners()) whisper.removeActionListener(l);
                whisper.addActionListener(a -> onWhisper.accept(nick));
                onlineMenu.show(onlineList, e.getX(), e.getY());
            }
        });

        // ---- 아래쪽: [친구 | 전체 접속자] 탭
        cardPanel.setOpaque(false);
        cardPanel.add(friends, "friends");
        cardPanel.add(scroll(onlineList), "online");
        friendTab.addActionListener(e -> {
            cards.show(cardPanel, "friends");
            selectTab(friendTab);
        });
        onlineTab.addActionListener(e -> {
            cards.show(cardPanel, "online");
            selectTab(onlineTab);
        });
        friends.setOnReceivedCountChanged(n -> {
            friendRequestCount = n;
            updateTabTitles();
        });
        JPanel tabs = new JPanel(new GridLayout(1, 2, 4, 0));
        tabs.setOpaque(false);
        tabs.add(friendTab);
        tabs.add(onlineTab);
        selectTab(friendTab);
        updateTabTitles();

        JPanel bottomSection = new JPanel(new BorderLayout(0, 8));
        bottomSection.setOpaque(false);
        bottomSection.add(tabs, BorderLayout.NORTH);
        bottomSection.add(cardPanel, BorderLayout.CENTER);

        add(roomSection);
        add(bottomSection);
    }

    private void selectTab(FlatButton selected) {
        friendTab.setStyle(selected == friendTab ? FlatButton.Style.SECONDARY : FlatButton.Style.GHOST);
        onlineTab.setStyle(selected == onlineTab ? FlatButton.Style.SECONDARY : FlatButton.Style.GHOST);
    }

    private void updateTabTitles() {
        friendTab.setText(friendRequestCount > 0 ? "친구 (요청 " + friendRequestCount + ")" : "친구");
        onlineTab.setText("접속자 " + onlineCount);
    }

    private static FlatButton tabButton() {
        FlatButton b = new FlatButton("", FlatButton.Style.GHOST);
        b.setFont(Theme.bold(12));
        b.setBorder(Theme.padding(6, 6));
        return b;
    }

    /** ROOM_MEMBERS 수신 */
    public void setMembers(Message msg, int max) {
        String owner = msg.get("owner");
        String selected = memberList.getSelectedValue() == null ? null : memberList.getSelectedValue().nickname();
        members.clear();
        for (String[] r : msg.getTable("members")) {
            members.addElement(new Member(r[0], Protocol.STATUS_IN_GAME.equals(r[1]), r[0].equals(owner),
                    Protocol.STATUS_OFFLINE.equals(r[1])));
        }
        memberTitle.setText("방 참여자  " + members.size() + "/" + max);
        for (int i = 0; i < members.size(); i++) {
            if (members.get(i).nickname().equals(selected)) memberList.setSelectedIndex(i);
        }
        updateChallengeButton();
    }

    public void clearMembers() {
        members.clear();
        memberTitle.setText("방 참여자");
        updateChallengeButton();
    }

    public boolean isMemberInGame(String nickname) {
        for (int i = 0; i < members.size(); i++) {
            if (members.get(i).nickname().equals(nickname)) return members.get(i).inGame();
        }
        return false;
    }

    /** USER_LIST 수신 */
    public void setOnlineUsers(List<String> users) {
        online.clear();
        users.forEach(online::addElement);
        onlineCount = users.size();
        updateTabTitles();
    }

    /** 참여자·접속자 우클릭 메뉴의 "귓속말 보내기" */
    public void setOnWhisper(Consumer<String> onWhisper) {
        this.onWhisper = onWhisper;
    }

    public void setOnSpectate(Consumer<String> onSpectate) {
        this.onSpectate = onSpectate;
    }

    /** 고른 사람이 게임 중이면 "관전하기", 아니면 "1:1 대결 신청" */
    private void updateChallengeButton() {
        Member m = memberList.getSelectedValue();
        boolean other = m != null && !m.nickname().equals(myNickname) && !m.offline();
        boolean watch = other && m.inGame();
        challenge.setText(watch ? "관전하기" : "1:1 대결 신청");
        challenge.setToolTipText(watch ? m.nickname() + " 님의 게임을 관전합니다" : "목록에서 상대를 고른 뒤 누르세요");
        challenge.setEnabled(other);
    }

    /** 내가 지금 보는 방의 방장인지 (그러면 다른 참여자 줄에 퇴출 버튼이 보인다. 게임 중인 사람도 내보낼 수 있다) */
    private boolean iAmOwner() {
        for (int i = 0; i < members.size(); i++) {
            if (members.get(i).owner() && members.get(i).nickname().equals(myNickname)) return true;
        }
        return false;
    }

    /** 점이 줄 위에 있으면 그 줄 번호, 아니면 -1 */
    private int indexAt(Point p) {
        int idx = memberList.locationToIndex(p);
        if (idx < 0 || !memberList.getCellBounds(idx, idx).contains(p)) return -1;
        return idx;
    }

    /** 그 줄의 [+] / [퇴출] 버튼 영역 (셀 왼쪽 위 기준). 없는 버튼은 null. 나 자신의 줄에는 둘 다 없다 */
    private Rectangle[] buttonRects(Member m, int cellWidth, int cellHeight) {
        Rectangle add = null;
        Rectangle kick = null;
        if (!m.nickname().equals(myNickname)) {
            boolean ownerView = iAmOwner();
            int y = (cellHeight - BUTTON_H) / 2;
            int right = cellWidth - BUTTON_RIGHT_PAD;
            // 퇴출은 맨 오른쪽, 친구 추가는 그 왼쪽. 방장이 아니면 친구 추가가 맨 오른쪽
            if (ownerView) {
                kick = new Rectangle(right - KICK_W, y, KICK_W, BUTTON_H);
                right -= KICK_W + BUTTON_GAP;
            }
            // 친구이거나 요청 중이어도 자리는 그대로 두고 흐리게 그린다 (모든 참여자 줄에 + 가 보인다)
            add = new Rectangle(right - ADD_W, y, ADD_W, BUTTON_H);
        }
        return new Rectangle[]{add, kick};
    }

    /** 줄 안에서 점이 어느 버튼 위인지 (ADD / KICK / NONE) */
    private int buttonAt(int index, Point p) {
        Rectangle cell = memberList.getCellBounds(index, index);
        Rectangle[] rects = buttonRects(members.get(index), cell.width, cell.height);
        Point local = new Point(p.x - cell.x, p.y - cell.y);
        if (rects[0] != null && rects[0].contains(local)) return ADD;
        if (rects[1] != null && rects[1].contains(local)) return KICK;
        return NONE;
    }

    /** 이 줄이 버튼에 내줘야 하는 오른쪽 너비 (이름이 버튼 밑으로 들어가지 않게) */
    private int reservedWidth(Member m) {
        if (m.nickname().equals(myNickname)) return 0;
        int w = BUTTON_RIGHT_PAD;
        if (iAmOwner()) w += KICK_W + BUTTON_GAP;
        return w + ADD_W + BUTTON_GAP;
    }

    private static JScrollPane scroll(JList<?> list) {
        JScrollPane s = new JScrollPane(list);
        s.setBorder(null);
        s.getViewport().setBackground(Theme.SURFACE_LOW);
        return s;
    }

    private static JLabel sectionTitle(String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.bold(12));
        l.setForeground(Theme.TEXT_SUBTLE);
        l.setBorder(BorderFactory.createEmptyBorder(0, 4, 2, 0));
        return l;
    }

    private class MemberRenderer implements ListCellRenderer<Member> {
        private Member shown;
        private int shownIndex;
        /** 줄 전체. 이름 같은 자식들을 그린 다음, 그 위 오른쪽에 [+] [퇴출] 버튼을 그린다 */
        private final JPanel cell = new JPanel(new BorderLayout(8, 0)) {
            @Override
            protected void paintChildren(Graphics g) {
                super.paintChildren(g);
                if (shown != null) paintButtons((Graphics2D) g, shown, shownIndex, getWidth(), getHeight());
            }
        };
        private final JLabel avatar = new JLabel();
        private final JLabel name = new JLabel();
        private final JLabel status = new JLabel();
        /** 버튼이 그려질 오른쪽 빈 자리 */
        private final JPanel reserved = new JPanel();

        MemberRenderer() {
            cell.setBorder(Theme.padding(4, 6));
            name.setFont(Theme.bold(13));
            status.setFont(Theme.font(11));
            JPanel text = new JPanel(new GridLayout(2, 1));
            text.setOpaque(false);
            text.add(name);
            text.add(status);
            reserved.setOpaque(false);
            cell.add(avatar, BorderLayout.WEST);
            cell.add(text, BorderLayout.CENTER);
            cell.add(reserved, BorderLayout.EAST);
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Member> list, Member m, int index,
                                                      boolean selected, boolean focus) {
            shown = m;
            shownIndex = index;
            Color dot = m.offline() ? Theme.TEXT_SUBTLE : m.inGame() ? Theme.WARNING : Theme.SUCCESS;
            avatar.setIcon(new Avatar(m.nickname(), 34, dot));
            name.setText(m.nickname() + (m.owner() ? "  [방장]" : "") + (m.nickname().equals(myNickname) ? " (나)" : ""));
            name.setForeground(m.offline() ? Theme.TEXT_MUTED : Theme.TEXT);
            status.setText(m.offline() ? "오프라인" : m.inGame() ? "게임 중" : "대기 중");
            status.setForeground(m.offline() ? Theme.TEXT_SUBTLE : m.inGame() ? Theme.WARNING : Theme.SUCCESS);
            reserved.setPreferredSize(new Dimension(reservedWidth(m), 1));
            cell.setBackground(selected ? Theme.SURFACE_HIGH : Theme.SURFACE_LOW);
            cell.setOpaque(true);
            return cell;
        }
    }

    /** 한 줄 오른쪽의 [+] [퇴출] 버튼을 그린다 */
    private void paintButtons(Graphics2D g, Member m, int index, int cellWidth, int cellHeight) {
        Rectangle[] rects = buttonRects(m, cellWidth, cellHeight);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        if (rects[0] != null) {
            Rectangle r = rects[0];
            boolean done = friends.isFriendOrPending(m.nickname());
            boolean hover = !done && index == hoverIndex && hoverButton == ADD;
            g2.setColor(hover ? Theme.PRIMARY : Theme.SURFACE_HIGH);
            g2.fillRoundRect(r.x, r.y, r.width, r.height, 10, 10);
            g2.setColor(hover ? Color.WHITE : done ? Theme.TEXT_SUBTLE : Theme.PRIMARY_DARK);
            g2.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int cx = r.x + r.width / 2;
            int cy = r.y + r.height / 2;
            g2.drawLine(cx - 5, cy, cx + 5, cy); // 가로선
            g2.drawLine(cx, cy - 5, cx, cy + 5); // 세로선
        }
        if (rects[1] != null) {
            Rectangle r = rects[1];
            boolean hover = index == hoverIndex && hoverButton == KICK;
            g2.setColor(hover ? Theme.ERROR : new Color(Theme.ERROR.getRed(), Theme.ERROR.getGreen(), Theme.ERROR.getBlue(), 30));
            g2.fillRoundRect(r.x, r.y, r.width, r.height, 10, 10);
            g2.setColor(hover ? Color.WHITE : Theme.ERROR);
            // 그림: 사람 모양 위에 작은 x 표시 ("이 사람을 내보낸다")
            g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            int cx = r.x + r.width / 2 - 3;
            int cy = r.y + r.height / 2;
            g2.fillOval(cx - 3, cy - 8, 7, 7);                       // 머리
            g2.fillArc(cx - 7, cy + 0, 15, 14, 0, 180);              // 어깨
            g2.setColor(hover ? Color.WHITE : Theme.ERROR);
            g2.drawLine(cx + 6, cy - 7, cx + 12, cy - 1);            // x
            g2.drawLine(cx + 12, cy - 7, cx + 6, cy - 1);
        }
        g2.dispose();
    }
}
