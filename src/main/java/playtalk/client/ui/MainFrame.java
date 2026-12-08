package playtalk.client.ui;

import playtalk.client.ClientMain;
import playtalk.client.game.GameController;
import playtalk.client.net.ServerConnection;
import playtalk.client.ui.components.FlatButton;
import playtalk.common.Message;
import playtalk.common.MessageType;
import playtalk.common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.Box;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 메인 화면 (디스코드형 3단 레이아웃).
 * <pre>
 * ┌──────────────────── 상단바 ────────────────────┐
 * │ 방 목록 │        채팅          │  참여자/접속자 │
 * └─────────┴──────────────────────┴────────────────┘
 * </pre>
 * 서버 메시지를 받아 각 패널에 전달하는 역할만 하고, 화면 세부 구현은 패널 클래스에 있다.
 */
public class MainFrame extends JFrame {

    private final ServerConnection connection;
    private final String nickname;
    private final RoomListPanel roomList;
    private final MemberPanel members;
    private final FriendPanel friends;
    private final HomePanel home;
    private final GameController games;
    /** 참여 중인 방마다 채팅 화면이 하나씩 있다 (방을 오가도 대화가 그대로 남는다) */
    private final Map<Integer, RoomView> joined = new LinkedHashMap<>();
    private final CardLayout centerCards = new CardLayout();
    private final JPanel center = new JPanel(centerCards);
    /** 지금 보고 있는 방 (홈 화면이면 -1) */
    private int viewedRoomId = -1;

    /** 참여 중인 방 하나의 화면과 상태 */
    private static final class RoomView {
        final int id;
        final int max;
        final String title;
        final ChatPanel chat;
        Message members;
        int unread;

        RoomView(int id, int max, String title, ChatPanel chat) {
            this.id = id;
            this.max = max;
            this.title = title;
            this.chat = chat;
        }
    }
    /** 이 폭보다 좁으면 채팅방 목록을 자동으로 접는다 */
    private static final int NARROW_WIDTH = 1100;
    private boolean wasNarrow;
    /** 이 폭보다 좁으면 오른쪽 참여자·친구 패널도 자동으로 접는다 */
    private static final int VERY_NARROW_WIDTH = 900;
    private boolean wasVeryNarrow;
    private JLabel subtitle;

    private boolean waitingStatsDialog;
    private boolean waitingRanking;
    /** 탈퇴 완료로 서버가 연결을 끊는 중 (연결 끊김 알림을 띄우지 않기 위해) */
    private boolean accountDeleted;
    /** 마지막으로 나에게 귓속말을 보낸 사람 (/r 답장용) */
    private String lastWhisperFrom;

    public MainFrame(ServerConnection connection, String nickname) {
        super("PlayTalk - " + nickname);
        this.connection = connection;
        this.nickname = nickname;

        roomList = new RoomListPanel(nickname, this::joinRoom, this::createRoom, this::openStats);
        friends = new FriendPanel(this::requestFriend, this::replyFriend, this::removeFriend);
        members = new MemberPanel(nickname, target -> games().challenge(target), this::kickMember, friends);
        games = new GameController(this, connection, nickname);
        games.setStatsOpener(this::openRoomStats);
        games.setVersusOpener(this::openVersusStats);
        roomList.setOnDelete(this::deleteRoom);
        roomList.setOnLeave(this::leaveRoom);
        home = new HomePanel(nickname, this::joinRoom, this::createRoom, target -> games().challenge(target), this::openRanking);
        center.add(home, "home");
        friends.setOnChallenge(target -> games().challenge(target));
        members.setOnSpectate(target -> games().spectate(viewedRoomId, target));
        members.setOnWhisper(this::whisperTo);
        friends.setOnWhisper(this::whisperTo);
        // 방 밖(홈 화면)에서는 대결 신청 결과 같은 안내를 홈 화면에 띄운다
        games.setNotifier(text -> {
            RoomView view = joined.get(viewedRoomId);
            if (view != null) view.chat.appendSystem(text);
            else home.showNotice(text);
        });

        JPanel root = new JPanel(new BorderLayout());
        root.add(buildTopBar(), BorderLayout.NORTH);
        root.add(roomList, BorderLayout.WEST);
        root.add(center, BorderLayout.CENTER);
        root.add(members, BorderLayout.EAST);
        setContentPane(root);

        registerListeners();

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                connection.logout();
                dispose();
                System.exit(0);
            }
        });
        setMinimumSize(new Dimension(760, 560));
        setSize(1200, 760);
        // 창이 좁아지면 채팅방 목록을 자동으로 접고, 넓어지면 다시 편다 (버튼으로 언제든 바꿀 수 있다)
        addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentResized(java.awt.event.ComponentEvent e) {
                boolean narrow = getWidth() < NARROW_WIDTH;
                if (narrow != wasNarrow) {
                    wasNarrow = narrow;
                    setRoomListVisible(!narrow);
                }
                boolean veryNarrow = getWidth() < VERY_NARROW_WIDTH;
                if (veryNarrow != wasVeryNarrow) {
                    wasVeryNarrow = veryNarrow;
                    setMemberPanelVisible(!veryNarrow);
                }
                subtitle.setVisible(getWidth() >= 900);
            }
        });
        setLocationRelativeTo(null);

        connection.send(Message.of(MessageType.STATS_REQUEST));
        connection.send(Message.of(MessageType.RANKING_REQUEST)); // 홈 화면 랭킹 TOP 3
    }

    private GameController games() {
        return games;
    }

    private JPanel buildTopBar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(Theme.TITLE_BAR);
        bar.setBorder(Theme.padding(8, 16));
        JLabel logo = new JLabel("PlayTalk");
        logo.setFont(Theme.bold(16));
        logo.setForeground(Theme.TITLE_TEXT);
        JLabel sub = new JLabel("  실시간 채팅 & 미니게임");
        sub.setFont(Theme.font(12));
        sub.setForeground(Theme.TITLE_MUTED);
        // 왼쪽 채팅방 목록 접기/펴기
        FlatButton menu = new FlatButton("", FlatButton.Style.DARK);
        menu.setIcon(new MenuIcon(18));
        menu.setBorder(Theme.padding(5, 8));
        menu.setToolTipText("채팅방 목록 접기/펴기");
        menu.addActionListener(e -> setRoomListVisible(!roomList.isVisible()));
        subtitle = sub;
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        left.add(menu);
        left.add(Box.createHorizontalStrut(10));
        left.add(logo);
        left.add(sub);

        FlatButton stats = new FlatButton("내 전적", FlatButton.Style.DARK);
        stats.setBorder(Theme.padding(5, 12));
        stats.addActionListener(e -> openStats());
        FlatButton ranking = new FlatButton("랭킹", FlatButton.Style.DARK);
        ranking.setBorder(Theme.padding(5, 12));
        ranking.addActionListener(e -> openRanking());
        FlatButton account = new FlatButton("계정", FlatButton.Style.DARK);
        account.setBorder(Theme.padding(5, 12));
        JPopupMenu accountMenu = new JPopupMenu();
        JMenuItem logout = new JMenuItem("로그아웃");
        logout.addActionListener(e -> logout());
        JMenuItem withdraw = new JMenuItem("회원 탈퇴...");
        withdraw.setForeground(Theme.ERROR);
        logout.setPreferredSize(new Dimension(150, logout.getPreferredSize().height));
        withdraw.addActionListener(e -> withdraw());
        accountMenu.add(logout);
        accountMenu.addSeparator();
        accountMenu.add(withdraw);
        account.addActionListener(e -> {
            // 버튼 아래, 오른쪽 끝을 맞춰서 연다
            accountMenu.show(account, account.getWidth() - accountMenu.getPreferredSize().width, account.getHeight() + 6);
        });
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        right.setOpaque(false);
        right.add(ranking);
        right.add(stats);
        right.add(account);
        // 오른쪽 참여자·친구 패널 접기/펴기
        FlatButton people = new FlatButton("", FlatButton.Style.DARK);
        people.setIcon(new PanelIcon(18));
        people.setBorder(Theme.padding(5, 8));
        people.setToolTipText("참여자·친구 패널 접기/펴기");
        people.addActionListener(e -> setMemberPanelVisible(!members.isVisible()));
        right.add(people);

        bar.add(left, BorderLayout.WEST);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    // ------------------------------------------------------------------ server → UI

    private void registerListeners() {
        connection.on(MessageType.ROOM_LIST, msg -> {
            roomList.setRooms(msg);
            home.setRoomList(msg);
        });
        connection.on(MessageType.USER_LIST, msg -> members.setOnlineUsers(msg.getList("users")));

        connection.on(MessageType.ROOM_JOINED, msg -> {
            int roomId = msg.getInt("roomId", -1);
            if (joined.containsKey(roomId)) {
                showRoom(roomId);
                return;
            }
            games.forgetRoom(roomId); // 이 방의 대기실 상태는 서버가 새로 보내 준다
            int max = msg.getInt("max", 5);
            ChatPanel chat = new ChatPanel(nickname, text -> sendChat(roomId, text),
                    () -> games().openMultiGame(roomId), () -> leaveRoom(roomId), this::showHome);
            chat.showRoom(msg.get("title"), max, msg.get("owner"), msg.getBoolean("secret"));
            chat.setOnDelete(() -> deleteRoom(roomId));
            chat.setOnSpectate(target -> games().spectate(roomId, target));
            chat.setOnTyping(typing -> connection.send(Message.of(MessageType.TYPING)
                    .put("roomId", roomId).put("typing", typing)));
            joined.put(roomId, new RoomView(roomId, max, msg.get("title"), chat));
            center.add(chat, "room" + roomId);

            chat.setLastSeq(msg.getLong("historyUpTo", 0)); // 들어온 시점까지는 읽은 것으로 친다
            int history = msg.getInt("history", 0);
            if (history > 0) {
                long upTo = msg.getLong("historyUpTo", 0);
                chat.showHistoryOffer(history, () -> connection.send(Message.of(MessageType.CHAT_HISTORY_REQUEST)
                        .put("roomId", roomId).put("upTo", upTo)));
            }
            if (msg.getBoolean("restored")) {
                // 서버가 다시 켜진 뒤 로그인하면서 원래 있던 방으로 자동으로 돌아온 경우: 화면은 바꾸지 않고 알려만 준다
                refreshRoomBadges();
                home.showNotice("서버가 다시 켜져 '" + msg.get("title") + "' 채팅방으로 돌아왔어요.");
                return;
            }
            showRoom(roomId); // 새로 들어간 방을 바로 보여준다
        });
        connection.on(MessageType.ROOM_LEFT, msg -> removeRoomView(msg.getInt("roomId", -1)));
        // 방장이 나를 내보냈거나 방을 폭파했을 때: 화면을 정리하고 이유를 알려 준다
        connection.on(MessageType.ROOM_KICKED, msg -> {
            if (removeRoomView(msg.getInt("roomId", -1))) {
                Dialogs.alert(this, Dialogs.Kind.WARNING, "강제퇴장되었어요",
                        "방장이 나를 '" + msg.get("title") + "' 채팅방에서 내보냈어요.");
            }
        });
        connection.on(MessageType.ROOM_DESTROYED, msg -> {
            if (removeRoomView(msg.getInt("roomId", -1))) {
                Dialogs.alert(this, Dialogs.Kind.DANGER, "채팅방이 폭파되었어요",
                        "방장이 '" + msg.get("title") + "' 채팅방을 없앴어요.");
            }
        });
        connection.on(MessageType.ROOM_MEMBERS, msg -> {
            RoomView view = joined.get(msg.getInt("roomId", -1));
            if (view == null) return;
            view.members = msg;
            view.chat.setMemberCount(msg.getTable("members").size(), view.max);
            view.chat.setOwner(msg.get("owner"));
            java.util.List<String> names = new java.util.ArrayList<>();
            for (String[] r : msg.getTable("members")) names.add(r[0]);
            view.chat.setRoomMembers(names);
            boolean iAmPlaying = false;
            for (String[] r : msg.getTable("members")) {
                if (r[0].equals(nickname) && Protocol.STATUS_IN_GAME.equals(r[1])) iAmPlaying = true;
            }
            view.chat.setGames(msg.getTable("games"), iAmPlaying);
            if (view.id == viewedRoomId) members.setMembers(msg, view.max);
        });
        connection.on(MessageType.ROOM_FAIL, msg ->
                Dialogs.alert(this, Dialogs.Kind.WARNING, "채팅방에 들어갈 수 없어요", msg.get("reason")));

        connection.on(MessageType.CHAT, msg -> {
            RoomView view = joined.get(msg.getInt("roomId", -1));
            if (view == null) return;
            view.chat.appendChat(msg.get("from"), msg.get("text"), msg.get("time"), msg.getLong("seq", 0));
            if (view.id == viewedRoomId) {
                if (!msg.get("from").equals(nickname)) sendRead(view);
            } else { // 보고 있지 않은 방의 새 채팅은 방 목록에 개수로 표시
                view.unread++;
                refreshRoomBadges();
            }
        });

        connection.on(MessageType.TYPING, msg -> {
            RoomView view = joined.get(msg.getInt("roomId", -1));
            if (view != null) view.chat.setTyping(msg.get("nickname"), msg.getBoolean("typing"));
        });
        // 귓속말: 보고 있는 방의 채팅에 보라색으로 보여 준다. 홈 화면이면 홈에 알림
        connection.on(MessageType.WHISPER, msg -> {
            String from = msg.get("from");
            if (!from.equals(nickname)) lastWhisperFrom = from;
            RoomView view = joined.get(viewedRoomId);
            if (view != null) {
                view.chat.appendWhisper(from, msg.get("to"), msg.get("text"), msg.get("time"));
            } else if (from.equals(nickname)) {
                home.showNotice(msg.get("to") + " 님에게 귓속말을 보냈어요.");
            } else {
                home.showNotice("[귓속말] " + from + ": " + msg.get("text"));
            }
        });

        connection.on(MessageType.CHAT_READ, msg -> {
            RoomView view = joined.get(msg.getInt("roomId", -1));
            if (view != null) view.chat.setReads(msg.getTable("reads"));
        });
        connection.on(MessageType.CHAT_HISTORY, msg -> {
            RoomView view = joined.get(msg.getInt("roomId", -1));
            if (view != null) view.chat.showHistory(msg.getTable("messages"));
        });
        connection.on(MessageType.SYSTEM, msg -> {
            // roomId가 있으면 그 방에, 없으면 지금 보고 있는 방에 보여준다
            RoomView view = joined.get(msg.getInt("roomId", viewedRoomId));
            if (view != null) view.chat.appendSystem(msg.get("text"));
        });
        connection.on(MessageType.FRIEND_LIST, msg -> {
            friends.setFriendList(msg);
            home.setFriendList(msg);
        });
        connection.on(MessageType.FRIEND_NOTICE, msg -> friends.showNotice(msg.get("text"), msg.getBoolean("error")));
        connection.on(MessageType.FRIEND_REQUEST, msg ->
                friends.showNotice(msg.get("from") + " 님이 친구 요청을 보냈습니다.", false));

        connection.on(MessageType.ERROR, msg -> {
            if (!games.showErrorInGame(msg.get("text"))) {
                RoomView view = joined.get(viewedRoomId);
                if (view != null) view.chat.appendError(msg.get("text"));
                else Dialogs.alert(this, Dialogs.Kind.WARNING, "요청을 처리할 수 없어요", msg.get("text"));
            }
        });

        connection.on(MessageType.STATS, msg -> {
            if (!msg.get("nickname").equals(nickname)) return;
            roomList.setStats(msg.getInt("win", 0), msg.getInt("loss", 0), msg.getInt("draw", 0));
            home.setStats(msg.getInt("win", 0), msg.getInt("loss", 0), msg.getInt("draw", 0));
            if (waitingStatsDialog) {
                waitingStatsDialog = false;
                new StatsDialog(this, msg).setVisible(true);
            }
        });
        connection.on(MessageType.RANKING, msg -> {
            home.setRankingList(msg);
            if (!waitingRanking) return;
            waitingRanking = false;
            RankingDialog.global(this, msg, nickname).setVisible(true);
        });
        connection.on(MessageType.ROOM_STATS, msg -> RankingDialog.room(this, msg, nickname).setVisible(true));
        connection.on(MessageType.VERSUS_STATS, msg -> RankingDialog.versus(this, msg, nickname).setVisible(true));
        // 게임이 끝나면 전적 갱신
        connection.on(MessageType.GAME_END, msg -> {
            connection.send(Message.of(MessageType.STATS_REQUEST));
            connection.send(Message.of(MessageType.RANKING_REQUEST));
        });

        connection.on(MessageType.ACCOUNT_DELETED, msg -> {
            accountDeleted = true;
            connection.close();
            dispose();
            Dialogs.alert(null, Dialogs.Kind.INFO, "회원 탈퇴가 완료되었어요", "그동안 PlayTalk를 이용해 주셔서 감사합니다.");
            ClientMain.showLogin();
        });
        connection.on(MessageType.ACCOUNT_DELETE_FAIL, msg ->
                Dialogs.alert(this, Dialogs.Kind.WARNING, "탈퇴하지 못했어요", msg.get("reason")));

        connection.onDisconnect(() -> {
            if (accountDeleted) return;
            Dialogs.alert(this, Dialogs.Kind.DANGER, "서버와의 연결이 끊어졌어요", "프로그램을 종료합니다.");
            System.exit(0);
        });
    }

    // ------------------------------------------------------------------ UI → server

    /** 참여 중인 방의 화면을 없앤다 (나가기, 강제퇴장, 방 폭파 공통). 참여 중이던 방이면 true */
    private boolean removeRoomView(int roomId) {
        RoomView view = joined.remove(roomId);
        if (view == null) return false;
        games.forgetRoom(view.id);
        center.remove(view.chat);
        if (view.id == viewedRoomId) showHome();
        else refreshRoomBadges();
        return true;
    }

    /** 이미 참여 중인 방이면 화면만 전환하고, 아니면 서버에 입장을 요청한다 */
    private void joinRoom(int roomId) {
        if (joined.containsKey(roomId)) {
            showRoom(roomId);
            return;
        }
        RoomListPanel.RoomItem room = roomList.find(roomId);
        // 비밀방은 비밀번호를 입력해야 들어갈 수 있다 (방장 본인은 건너뛴다). 이 창이 입장 확인을 겸한다
        if (room != null && room.secret() && !room.owner().equals(nickname)) {
            String password = Dialogs.password(this, Dialogs.Kind.QUESTION,
                    "'" + room.title() + "'은 비밀 채팅방이에요",
                    "현재 " + room.current() + "/" + room.max() + "명 · 방장 " + room.owner()
                            + "\n입장하려면 비밀번호를 입력하세요.", "입장");
            if (password == null) return;
            connection.send(Message.of(MessageType.ROOM_JOIN).put("roomId", roomId).put("password", password));
            return;
        }
        // 아직 참여하지 않은 공개방이면 들어가기 전에 한 번 물어본다
        String heading = room != null ? "'" + room.title() + "' 채팅방에 입장할까요?" : "채팅방에 입장할까요?";
        String detail = room != null ? "현재 " + room.current() + "/" + room.max() + "명 · 방장 " + room.owner() : "";
        if (!Dialogs.confirm(this, Dialogs.Kind.QUESTION, heading, detail, "입장")) return;
        connection.send(Message.of(MessageType.ROOM_JOIN).put("roomId", roomId));
    }

    /** 참여 중인 방의 채팅 화면을 보여준다 (안 읽은 개수는 지운다) */
    private void showRoom(int roomId) {
        RoomView view = joined.get(roomId);
        if (view == null) return;
        viewedRoomId = roomId;
        view.unread = 0;
        centerCards.show(center, "room" + roomId);
        roomList.setCurrentRoom(roomId);
        refreshRoomBadges();
        if (view.members != null) members.setMembers(view.members, view.max);
        else members.clearMembers();
        games.onRoomChanged(roomId);
        sendRead(view); // 방을 열면 거기까지 읽은 것
    }

    /** 이 방의 마지막 메시지까지 읽었다고 서버에 알린다 (읽음 표시) */
    private void sendRead(RoomView view) {
        long seq = view.chat.getLastSeq();
        if (seq > 0) connection.send(Message.of(MessageType.CHAT_READ).put("roomId", view.id).put("seq", seq));
    }

    private void setRoomListVisible(boolean visible) {
        roomList.setVisible(visible);
        getContentPane().revalidate();
        getContentPane().repaint();
    }

    private void setMemberPanelVisible(boolean visible) {
        members.setVisible(visible);
        getContentPane().revalidate();
        getContentPane().repaint();
    }

    /** 코드로 그린 오른쪽 패널 아이콘 (네모 안 오른쪽 칸) */
    private static final class PanelIcon implements javax.swing.Icon {
        private final int size;

        PanelIcon(int size) {
            this.size = size;
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(Theme.TITLE_TEXT);
            g2.setStroke(new java.awt.BasicStroke(Math.max(1.6f, size / 10f)));
            int pad = size / 8;
            int w = size - pad * 2, h = size - pad * 3;
            g2.drawRoundRect(x + pad, y + pad + pad / 2, w, h, 4, 4);
            int split = x + pad + w * 6 / 10;
            g2.fillRect(split, y + pad + pad / 2, x + pad + w - split, h);
            g2.dispose();
        }
    }

    /** 코드로 그린 메뉴(햄버거) 아이콘 */
    private static final class MenuIcon implements javax.swing.Icon {
        private final int size;

        MenuIcon(int size) {
            this.size = size;
        }

        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
            java.awt.Graphics2D g2 = (java.awt.Graphics2D) g.create();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(Theme.TITLE_TEXT);
            int h = Math.max(2, size / 9);
            for (int i = 0; i < 3; i++) {
                int yy = y + size / 5 + i * (size * 3 / 10);
                g2.fillRoundRect(x + 1, yy, size - 2, h, h, h);
            }
            g2.dispose();
        }
    }

    /** 방에서 나가지 않고 홈 화면으로 돌아간다 (참여 중인 방은 그대로 남는다) */
    private void showHome() {
        viewedRoomId = -1;
        centerCards.show(center, "home");
        roomList.setCurrentRoom(-1);
        refreshRoomBadges();
        members.clearMembers();
        games.onRoomChanged(-1);
    }

    private void refreshRoomBadges() {
        Map<Integer, Integer> unread = new HashMap<>();
        joined.forEach((id, v) -> unread.put(id, v.unread));
        roomList.setJoined(new HashSet<>(joined.keySet()), unread);
    }

    private void createRoom() {
        CreateRoomDialog.Result r = new CreateRoomDialog(this).showDialog();
        if (r != null) {
            Message create = Message.of(MessageType.ROOM_CREATE).put("title", r.title()).put("max", r.max())
                    .put("secret", r.secret());
            if (r.secret()) create.put("password", r.password());
            connection.send(create);
        }
    }

    // ---- 친구
    private void requestFriend(String target) {
        connection.send(Message.of(MessageType.FRIEND_REQUEST).put("target", target));
    }

    private void replyFriend(String from, boolean accept) {
        connection.send(Message.of(MessageType.FRIEND_REPLY).put("from", from).put("accept", accept));
    }

    private void removeFriend(String target) {
        connection.send(Message.of(MessageType.FRIEND_REMOVE).put("target", target));
    }

    /**
     * 방장이 채팅방을 폭파한다 (확인 후). 다른 사람이 있으면 모두 내보낸다.
     */
    private void deleteRoom(int roomId) {
        RoomListPanel.RoomItem room = roomList.find(roomId);
        String name = room != null ? "'" + room.title() + "' 채팅방" : "이 채팅방";
        int others = room == null ? 0 : room.current() - (joined.containsKey(roomId) ? 1 : 0);
        String detail = others > 0
                ? "지금 있는 " + others + "명이 모두 방에서 내보내지고, 채팅방과 대화 기록이 사라져요. 되돌릴 수 없어요."
                : "채팅방이 목록에서 사라지고, 대화 기록도 다시 볼 수 없어요. 되돌릴 수 없어요.";
        // 남은 사람이 있으면 목록 창이 폭파 확인을 겸하고, 혼자뿐이면 기존 확인 창을 쓴다
        if (others > 0 && joined.get(roomId) != null && joined.get(roomId).members != null) {
            FriendSuggestDialog.Result r = exitDialog(joined.get(roomId), FriendSuggestDialog.Mode.BLOW, "방을 폭파하시겠습니까?", detail);
            if (r == null) return;
            if (!r.newOwner().isEmpty()) { // 폭파 대신 방장을 넘기고 나간다
                connection.send(Message.of(MessageType.ROOM_LEAVE).put("roomId", roomId).put("newOwner", r.newOwner()));
                return;
            }
        } else if (!Dialogs.confirm(this, Dialogs.Kind.DANGER, name + "을 폭파할까요?", detail, "폭파")) {
            return;
        }
        connection.send(Message.of(MessageType.ROOM_DELETE).put("roomId", roomId));
    }

    /**
     * 방에서 나간다. 다른 사람이 있는 방의 방장이면 먼저 "방장 지정하기 / 그냥 나가기"를 고르게 한다.
     * 그냥 나가면 서버가 방장 다음으로 들어온 사람에게 방장을 넘긴다.
     */
    private void leaveRoom(int roomId) {
        RoomView view = joined.get(roomId);
        Message m = view == null ? null : view.members;
        if (m != null && m.get("owner").equals(nickname)) {
            java.util.List<String> others = new java.util.ArrayList<>();
            for (String[] r : m.getTable("members")) {
                if (!r[0].equals(nickname)) others.add(r[0]);
            }
            if (!others.isEmpty()) {
                // 방장은 이 창 하나에서 양도할 사람을 고르거나 그냥 나간다
                FriendSuggestDialog.Result r = exitDialog(view, FriendSuggestDialog.Mode.OWNER_LEAVE, "방을 나가시겠습니까?", "방장이에요.");
                if (r == null) return; // 취소
                Message leave = Message.of(MessageType.ROOM_LEAVE).put("roomId", roomId);
                if (!r.newOwner().isEmpty()) leave.put("newOwner", r.newOwner());
                connection.send(leave);
                return;
            }
        }
        // 나 혼자 남은 방이면 나가는 순간 방이 폭파된다 (서버가 빈 방을 지운다). 미리 알려 준다
        if (view != null && (m == null || m.getTable("members").size() <= 1)) {
            if (!Dialogs.confirm(this, Dialogs.Kind.DANGER, "마지막으로 나가면 방이 폭파돼요",
                    "'" + view.title + "' 채팅방에 아무도 없게 되어 방과 대화 기록이 사라져요. 나갈까요?", "나가기")) return;
        }
        // 친구 추가할 사람이 남아 있을 때만 확인 창을 띄운다 (모두 친구면 바로 나감)
        if (needsFriendPrompt(view) && exitDialog(view, FriendSuggestDialog.Mode.LEAVE, "방을 나가시겠습니까?", "") == null) return;
        connection.send(Message.of(MessageType.ROOM_LEAVE).put("roomId", roomId));
    }

    /** 방에 나 말고 아직 친구가 아닌(요청도 안 한) 사람이 있는지 */
    private boolean needsFriendPrompt(RoomView view) {
        if (view == null || view.members == null) return false;
        for (String[] r : view.members.getTable("members")) {
            if (!r[0].equals(nickname) && !friends.isFriendOrPending(r[0])) return true;
        }
        return false;
    }

    /**
     * 나가기/폭파 확인 창: 방에 남는 사람을 쭉 보여 주고, 친구가 아닌 사람은 + 버튼으로 바로 요청하게 한다.
     * 반환: 확인하면 결과(방장 양도 대상 포함), 취소하면 null
     */
    private FriendSuggestDialog.Result exitDialog(RoomView view, FriendSuggestDialog.Mode mode, String question, String info) {
        java.util.List<FriendSuggestDialog.Row> rows = new java.util.ArrayList<>();
        for (String[] r : view.members.getTable("members")) {
            String nick = r[0];
            if (nick.equals(nickname)) continue;
            FriendSuggestDialog.Relation rel = friends.isFriend(nick) ? FriendSuggestDialog.Relation.FRIEND
                    : friends.isFriendOrPending(nick) ? FriendSuggestDialog.Relation.PENDING
                    : FriendSuggestDialog.Relation.NONE;
            rows.add(new FriendSuggestDialog.Row(nick, rel));
        }
        return new FriendSuggestDialog(this, mode, question, info, rows, this::requestFriend).showDialog();
    }

    /** 방장이 지금 보고 있는 방의 참여자를 강제퇴장시킨다 (확인 후) */
    private void kickMember(String target) {
        RoomView view = joined.get(viewedRoomId);
        if (view == null) return;
        if (!Dialogs.confirm(this, Dialogs.Kind.DANGER, target + " 님을 내보낼까요?",
                "'" + view.title + "' 채팅방에서 강제퇴장돼요.", "내보내기")) return;
        connection.send(Message.of(MessageType.ROOM_KICK).put("roomId", view.id).put("target", target));
    }

    /** 채팅 입력. "/w 닉네임 내용"(또는 /귓)은 귓속말, "/r 내용"은 마지막으로 귓속말을 보낸 사람에게 답장 */
    private void sendChat(int roomId, String text) {
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("/w ") || text.startsWith("/귓 ")) {
            String[] parts = text.substring(text.indexOf(' ') + 1).strip().split("\\s+", 2);
            if (parts.length < 2 || parts[1].isBlank()) {
                RoomView view = joined.get(roomId);
                if (view != null) view.chat.appendError("귓속말은 '/w 닉네임 내용' 으로 보내요.");
                return;
            }
            sendWhisper(parts[0], parts[1]);
            return;
        }
        if (lower.startsWith("/r ")) {
            RoomView view = joined.get(roomId);
            if (lastWhisperFrom == null) {
                if (view != null) view.chat.appendError("아직 받은 귓속말이 없어요.");
                return;
            }
            sendWhisper(lastWhisperFrom, text.substring(3).strip());
            return;
        }
        connection.send(Message.of(MessageType.CHAT).put("roomId", roomId).put("text", text));
    }

    private void sendWhisper(String target, String text) {
        if (text.isBlank()) return;
        connection.send(Message.of(MessageType.WHISPER).put("target", target).put("text", text));
    }

    /** 참여자·접속자 메뉴의 "귓속말 보내기": 방을 보고 있으면 입력창에 "/w 닉네임 "을 채우고, 홈이면 입력 창을 띄운다 */
    private void whisperTo(String target) {
        RoomView view = joined.get(viewedRoomId);
        if (view != null) {
            view.chat.prefillInput("/w " + target + " ");
            return;
        }
        String text = Dialogs.input(this, Dialogs.Kind.QUESTION, target + " 님에게 귓속말",
                "상대에게만 보이는 메시지예요.", "보내기", playtalk.common.Protocol.CHAT_MAX_LENGTH);
        if (text != null) sendWhisper(target, text);
    }

    /** 게임 창의 "전적 보기": 그 게임을 한 채팅방의 전적만 요청한다 (방 밖에서 한 친구 대결이면 내 전적) */
    private void openRoomStats(int roomId) {
        if (roomId < 0) {
            openStats();
            return;
        }
        connection.send(Message.of(MessageType.ROOM_STATS_REQUEST).put("roomId", roomId));
    }

    /** 1:1 게임 창의 "전적 보기": 그 상대와 한 전적만 요청한다 */
    private void openVersusStats(String opponent) {
        connection.send(Message.of(MessageType.VERSUS_STATS_REQUEST).put("opponent", opponent));
    }

    // ---- 계정
    private void logout() {
        if (!Dialogs.confirm(this, Dialogs.Kind.QUESTION, "로그아웃할까요?",
                "진행 중인 게임이 있으면 기권으로 처리돼요.", "로그아웃")) return;
        connection.logout();
        dispose();
        ClientMain.showLogin();
    }

    /** 회원 탈퇴: 비밀번호를 한 번 더 입력받아 서버에 요청 (결과는 ACCOUNT_DELETED / ACCOUNT_DELETE_FAIL) */
    private void withdraw() {
        String pw = Dialogs.password(this, Dialogs.Kind.DANGER, "정말 탈퇴할까요?",
                nickname + " 계정과 친구 목록, 전적, 랭킹 기록이 모두 삭제되며 되돌릴 수 없어요.\n계속하려면 비밀번호를 입력하세요.",
                "탈퇴하기");
        if (pw != null) connection.send(Message.of(MessageType.ACCOUNT_DELETE).put("password", pw));
    }

    private void openRanking() {
        waitingRanking = true;
        connection.send(Message.of(MessageType.RANKING_REQUEST));
    }
    private void openStats() {
        waitingStatsDialog = true;
        connection.send(Message.of(MessageType.STATS_REQUEST));
    }

    @SuppressWarnings("unused")
    private static JPanel spacer(int w) {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setBorder(BorderFactory.createEmptyBorder(0, w, 0, 0));
        return p;
    }
}
