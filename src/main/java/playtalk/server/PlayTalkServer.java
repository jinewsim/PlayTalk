package playtalk.server;

import playtalk.common.Message;
import playtalk.common.MessageType;
import playtalk.common.Protocol;
import playtalk.server.account.AccountStore;
import playtalk.server.friend.FriendManager;
import playtalk.server.friend.FriendStore;
import playtalk.server.game.GameManager;
import playtalk.server.game.GameRegistry;
import playtalk.server.room.RoomManager;
import playtalk.server.room.RoomStore;
import playtalk.server.room.ChatHistory;
import playtalk.server.stats.StatsStore;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * PlayTalk 서버.
 *
 * <p>구조
 * <ul>
 *   <li>메인 스레드: {@link ServerSocket#accept()}로 접속을 받아 클라이언트마다 {@link ClientHandler} 스레드 생성</li>
 *   <li>{@link MessageRouter}: 메시지 타입별로 담당 매니저에 전달</li>
 *   <li>{@link UserManager} 접속자 / {@link RoomManager} 채팅방 / {@link GameManager} 게임 / {@link StatsStore} 전적</li>
 *   <li>{@link AccountStore} 회원 계정 / {@link FriendManager} 친구</li>
 * </ul>
 */
public class PlayTalkServer {

    private final int port;
    private final MessageRouter router = new MessageRouter();
    private final UserManager users = new UserManager();
    private final RoomManager rooms;
    private final GameManager games;
    private final StatsStore stats;
    private final ChatHistory chatHistory;
    private final AccountStore accounts;
    private final FriendManager friends;
    private final ExecutorService clientPool = Executors.newCachedThreadPool();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private volatile ServerSocket serverSocket;

    public PlayTalkServer(int port, Path dataDir) {
        this.port = port;
        this.stats = new StatsStore(dataDir.resolve("stats.csv"));
        this.chatHistory = new ChatHistory(dataDir.resolve("chat"));
        this.accounts = new AccountStore(dataDir.resolve("accounts.csv"));
        this.friends = new FriendManager(this, new FriendStore(dataDir.resolve("friends.csv")));
        this.rooms = new RoomManager(this, new RoomStore(dataDir.resolve("rooms.tsv")));
        this.games = new GameManager(this, new GameRegistry(), scheduler);

        router.on(MessageType.REGISTER, this::handleRegister);
        router.on(MessageType.LOGIN, this::handleLogin);
        router.on(MessageType.ACCOUNT_DELETE, this::handleAccountDelete);
        router.on(MessageType.STATS_REQUEST, (user, msg) ->
                user.send(stats.statsMessage(msg.get("nickname", user.nickname()))));
        router.on(MessageType.ROOM_STATS_REQUEST, (user, msg) ->
                user.send(stats.roomStatsMessage(msg.getInt("roomId", -1))));
        router.on(MessageType.VERSUS_STATS_REQUEST, (user, msg) ->
                user.send(stats.versusMessage(user.nickname(), msg.get("opponent", ""))));
        router.on(MessageType.RANKING_REQUEST, (user, msg) -> user.send(stats.rankingMessage()));
        router.on(MessageType.WHISPER, this::handleWhisper);
        rooms.registerHandlers(router);
        games.registerHandlers(router);
        friends.registerHandlers(router);
        rooms.addLeaveListener(games::onRoomLeave);
    }

    /** 서버 실행 (stop()이 호출될 때까지 반환하지 않음) */
    public void start() throws IOException {
        serverSocket = new ServerSocket(port);
        Log.info("PlayTalk 서버 시작 (포트 %d)", port);
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);
                ClientHandler handler = new ClientHandler(socket, this);
                Log.info("연결됨: %s", handler.remoteAddress());
                clientPool.execute(handler);
            } catch (IOException e) {
                if (!serverSocket.isClosed()) Log.error("접속 처리 실패: %s", e.getMessage());
            }
        }
    }

    public void stop() {
        rooms.beginShutdown();
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        for (ClientHandler c : users.all()) c.close();
        clientPool.shutdownNow();
        scheduler.shutdownNow();
    }

    // ------------------------------------------------------------------ register / login / logout

    private void handleRegister(ClientHandler client, Message msg) {
        if (client.isLoggedIn()) return;
        String nickname = msg.get("nickname").trim();
        String error = accounts.register(nickname, msg.get("password"));
        if (error != null) {
            client.send(Message.of(MessageType.REGISTER_FAIL).put("reason", error));
            return;
        }
        client.send(Message.of(MessageType.REGISTER_OK).put("nickname", nickname));
    }

    private void handleLogin(ClientHandler client, Message msg) {
        if (client.isLoggedIn()) return;
        String nickname = msg.get("nickname").trim();
        String error = Protocol.validateNickname(nickname);
        if (error == null && !accounts.check(nickname, msg.get("password"))) {
            error = accounts.exists(nickname)
                    ? "비밀번호가 올바르지 않습니다."
                    : "가입되지 않은 닉네임입니다. 먼저 회원가입을 해 주세요.";
        }
        if (error == null && !users.register(nickname, client)) {
            error = "이미 접속 중인 계정입니다.";
        }
        if (error != null) {
            client.send(Message.of(MessageType.LOGIN_FAIL).put("reason", error));
            return;
        }
        client.setNickname(nickname);
        Log.info("로그인: %s (%s)", nickname, client.remoteAddress());
        client.send(Message.of(MessageType.LOGIN_OK).put("nickname", nickname));
        client.send(rooms.roomListMessage());
        broadcastUserList();
        friends.onLogin(client);
        rooms.restoreRooms(client); // 접속이 끊기기 전에 있던 방으로 돌아간다
    }

    /**
     * 회원 탈퇴: 비밀번호를 한 번 더 확인한 뒤 계정, 친구 관계, 전적을 지우고 연결을 끊는다.
     * 방 퇴장, 게임 기권 처리 등은 연결이 끊길 때 onDisconnect에서 평소처럼 처리된다.
     */
    private void handleAccountDelete(ClientHandler client, Message msg) {
        String nickname = client.nickname();
        if (client.isInGame()) {
            // 게임 중에 나가면 패배로 전적이 다시 기록되므로 게임을 끝낸 뒤에만 허용
            client.send(Message.of(MessageType.ACCOUNT_DELETE_FAIL).put("reason", "게임 중에는 탈퇴할 수 없습니다. 게임을 마친 뒤 다시 시도하세요."));
            return;
        }
        if (!accounts.check(nickname, msg.get("password"))) {
            client.send(Message.of(MessageType.ACCOUNT_DELETE_FAIL).put("reason", "비밀번호가 올바르지 않습니다."));
            return;
        }
        accounts.delete(nickname);
        friends.onAccountDeleted(nickname);
        stats.removeUser(nickname);
        client.send(Message.of(MessageType.ACCOUNT_DELETED));
        client.close();
    }

    private static final DateTimeFormatter WHISPER_TIME = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN);

    /** 귓속말: 접속 중인 사람 한 명에게만 보낸다. 보낸 사람에게도 같은 메시지를 돌려줘 화면에 표시하게 한다 */
    private void handleWhisper(ClientHandler client, Message msg) {
        String target = msg.get("target").trim();
        String text = msg.get("text").strip();
        if (text.isEmpty()) return;
        if (target.equals(client.nickname())) {
            client.sendError("자기 자신에게는 귓속말을 보낼 수 없습니다.");
            return;
        }
        ClientHandler to = users.find(target);
        if (to == null) {
            client.sendError(target.isEmpty() ? "귓속말을 받을 사람을 입력하세요. 예) /w 닉네임 내용"
                    : target + " 님은 지금 접속 중이 아닙니다.");
            return;
        }
        if (text.length() > Protocol.CHAT_MAX_LENGTH) text = text.substring(0, Protocol.CHAT_MAX_LENGTH);
        Message whisper = Message.of(MessageType.WHISPER).put("from", client.nickname()).put("to", to.nickname())
                .put("text", text).put("time", LocalTime.now().format(WHISPER_TIME));
        to.send(whisper);
        client.send(whisper);
    }

    /** ClientHandler 스레드가 끝날 때 호출 (정상 종료, 비정상 끊김 모두) */
    void onDisconnect(ClientHandler client) {
        if (!client.isLoggedIn()) return;
        // 클라이언트가 꺼진 것뿐이면 방에 "오프라인"으로 남는다. 탈퇴한 계정은 돌아올 수 없으므로 방에서 완전히 뺀다
        if (accounts.exists(client.nickname())) rooms.goOffline(client);
        else rooms.leaveAll(client);
        games.onDisconnect(client);
        users.remove(client);
        Log.info("접속 종료: %s", client.nickname());
        broadcastUserList();
        friends.onLogout(client.nickname());
    }

    // ------------------------------------------------------------------ broadcast

    public void broadcastAll(Message message) {
        for (ClientHandler c : users.all()) c.send(message);
    }

    public void broadcastUserList() {
        broadcastAll(Message.of(MessageType.USER_LIST).putList("users", users.nicknames()));
    }

    // ------------------------------------------------------------------ accessors

    public MessageRouter router() {
        return router;
    }

    public UserManager users() {
        return users;
    }

    public RoomManager rooms() {
        return rooms;
    }

    public GameManager games() {
        return games;
    }

    public ChatHistory chatHistory() {
        return chatHistory;
    }

    public StatsStore stats() {
        return stats;
    }

    public AccountStore accounts() {
        return accounts;
    }

    public FriendManager friends() {
        return friends;
    }
}
