package playtalk.server.game;

import playtalk.common.GameType;
import playtalk.common.Message;
import playtalk.common.MessageType;
import playtalk.common.Protocol;
import playtalk.server.ClientHandler;
import playtalk.server.Log;
import playtalk.server.MessageRouter;
import playtalk.server.Participant;
import playtalk.server.PlayTalkServer;
import playtalk.server.room.ChatRoom;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 게임 초대(1:1), 대기실(다인용), 게임 세션 생성/진행/종료를 담당.
 *
 * <p>동시성: 게임 관련 상태는 전부 이 객체 하나의 잠금(synchronized)으로 보호한다.
 * 타이머 작업도 같은 잠금 안에서 실행되므로 GameSession 구현에서는 동기화를 신경 쓰지 않아도 된다.
 */
public class GameManager implements GameContext {

    private static final long LOBBY_EXPIRE_MS = 3 * 60 * 1000L;

    private final PlayTalkServer server;
    private final GameRegistry registry;
    private final ScheduledExecutorService scheduler;

    private final Map<String, Invite> invites = new HashMap<>();
    private final Map<String, GameSession> sessions = new HashMap<>();
    /** roomId → 대기실 */
    private final Map<Integer, Lobby> lobbies = new HashMap<>();
    /** sessionId → 게임이 시작된 채팅방 */
    private final Map<String, ChatRoom> sessionRooms = new HashMap<>();
    /** 끝난 게임의 채팅 상대. 게임이 끝나도 창이 열려 있는 동안은 계속 대화할 수 있다 (오래된 것부터 버린다) */
    private final Map<String, EndedChat> endedChats = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, EndedChat> eldest) {
            return size() > 100;
        }
    };
    private long sequence;

    private record EndedChat(List<Participant> players, List<Participant> spectators) {
    }

    private record Invite(String id, ClientHandler from, ClientHandler to, GameType type, int roomId, Cancellable timer) {
    }

    public GameManager(PlayTalkServer server, GameRegistry registry, ScheduledExecutorService scheduler) {
        this.server = server;
        this.registry = registry;
        this.scheduler = scheduler;
    }

    public void registerHandlers(MessageRouter router) {
        router.on(MessageType.GAME_INVITE, this::invite);
        router.on(MessageType.GAME_INVITE_REPLY, this::reply);
        router.on(MessageType.GAME_INVITE_CANCEL, this::cancelInvite);
        router.on(MessageType.LOBBY_OPEN, this::openLobby);
        router.on(MessageType.LOBBY_JOIN, this::joinLobby);
        router.on(MessageType.LOBBY_LEAVE, this::leaveLobby);
        router.on(MessageType.LOBBY_START, this::startLobby);
        router.on(MessageType.GAME_ACTION, this::action);
        router.on(MessageType.GAME_LEAVE, this::leaveGame);
        router.on(MessageType.GAME_CHAT, this::gameChat);
        router.on(MessageType.GAME_SPECTATE, this::spectate);
        router.on(MessageType.GAME_SPECTATE_LEAVE, this::stopSpectating);
    }

    // =================================================================== 1:1 초대

    private synchronized void invite(ClientHandler from, Message msg) {
        GameType type = GameType.parse(msg.get("game"));
        if (!registry.supports(type) || !type.isOneOnOne()) {
            from.sendError("1:1로 신청할 수 없는 게임입니다.");
            return;
        }
        ClientHandler to = server.users().find(msg.get("target"));
        String error = checkCanInvite(from, to);
        if (error != null) {
            from.sendError(error);
            return;
        }
        String id = nextId("I");
        Cancellable timer = schedule(() -> expireInvite(id), Protocol.INVITE_TIMEOUT_SECONDS * 1000L);
        invites.put(id, new Invite(id, from, to, type, msg.getInt("roomId", -1), timer));

        to.send(Message.of(MessageType.GAME_INVITE)
                .put("inviteId", id).put("from", from.nickname())
                .put("game", type.name()).put("timeout", Protocol.INVITE_TIMEOUT_SECONDS));
        from.send(inviteResult(id, to, type, "PENDING"));
        Log.info("게임 초대 %s: %s → %s (%s)", id, from.nickname(), to.nickname(), type);
    }

    /** 상대 화면의 상태는 늦게 바뀔 수 있어서 신청 조건을 서버에서 다시 확인한다. 신청할 수 있으면 null */
    private String checkCanInvite(ClientHandler from, ClientHandler to) {
        if (to == null) return "접속 중이 아닌 사용자입니다.";
        if (to == from) return "자기 자신에게는 신청할 수 없습니다.";
        if (sharedRoom(from, to, -1) == null && !areFriends(from, to)) {
            return "같은 채팅방에 있는 사용자나 친구에게만 신청할 수 있습니다.";
        }
        if (from.isInGame()) return "이미 게임 중입니다.";
        if (to.isInGame()) return to.nickname() + " 님은 이미 게임 중입니다.";
        if (hasPendingInvite(from)) return "이미 응답을 기다리는 초대가 있습니다.";
        if (hasPendingInvite(to)) return to.nickname() + " 님이 다른 초대에 응답 중입니다.";
        if (findLobbyOf(from) != null) return "대기실에서 먼저 나가세요.";
        if (findLobbyOf(to) != null) return to.nickname() + " 님은 다인용 게임 대기실에 있습니다.";
        return null;
    }

    private synchronized void reply(ClientHandler user, Message msg) {
        Invite inv = invites.get(msg.get("inviteId"));
        if (inv == null || inv.to() != user) {
            user.sendError("이미 만료된 초대입니다.");
            return;
        }
        invites.remove(inv.id());
        inv.timer().cancel();

        if (!msg.getBoolean("accept")) {
            sendInviteResult(inv, "DECLINED");
            return;
        }
        ChatRoom room = sharedRoom(inv.from(), inv.to(), inv.roomId());
        if (inv.from().isInGame() || inv.to().isInGame() || (room == null && !areFriends(inv.from(), inv.to()))) {
            sendInviteResult(inv, "CANCELLED");
            return;
        }
        sendInviteResult(inv, "ACCEPTED");
        // 같은 방이면 그 방의 게임(방 알림, 방 전적에 기록), 아니면 친구끼리 방 밖에서 하는 게임
        startSession(inv.type(), List.of(inv.from(), inv.to()), room);
    }

    /** 두 사람이 함께 참여 중인 채팅방. 여러 개면 대결을 신청한 방(roomId), 그 방이 아니면 먼저 입장한 방. 없으면 null */
    private static ChatRoom sharedRoom(ClientHandler a, ClientHandler b, int roomId) {
        ChatRoom shared = null;
        for (ChatRoom r : a.getRooms()) {
            if (b.isIn(r) && (shared == null || r.getId() == roomId)) shared = r;
        }
        return shared;
    }

    /** 메시지의 roomId에 해당하는 내가 참여 중인 방. roomId가 없고 참여 중인 방이 하나뿐이면 그 방. */
    private static ChatRoom roomFor(ClientHandler user, Message msg) {
        List<ChatRoom> mine = user.getRooms();
        int id = msg.getInt("roomId", -1);
        for (ChatRoom r : mine) {
            if (r.getId() == id) return r;
        }
        return id < 0 && mine.size() == 1 ? mine.get(0) : null;
    }

    private boolean areFriends(ClientHandler a, ClientHandler b) {
        return server.friends().areFriends(a.nickname(), b.nickname());
    }

    private synchronized void cancelInvite(ClientHandler user, Message msg) {
        Invite inv = invites.get(msg.get("inviteId"));
        if (inv == null || inv.from() != user) {
            user.sendError("이미 처리된 신청입니다.");
            return;
        }
        invites.remove(inv.id());
        inv.timer().cancel();
        sendInviteResult(inv, "CANCELLED");
    }

    private void expireInvite(String id) {
        Invite inv = invites.remove(id);
        if (inv != null) sendInviteResult(inv, "TIMEOUT");
    }

    private void sendInviteResult(Invite inv, String result) {
        Message m = inviteResult(inv.id(), inv.to(), inv.type(), result).put("from", inv.from().nickname());
        inv.from().send(m);
        inv.to().send(m);
    }

    private Message inviteResult(String id, ClientHandler to, GameType type, String result) {
        return Message.of(MessageType.GAME_INVITE_RESULT)
                .put("inviteId", id).put("target", to.nickname())
                .put("game", type.name()).put("result", result);
    }

    private boolean hasPendingInvite(ClientHandler user) {
        for (Invite inv : invites.values()) {
            if (inv.from() == user || inv.to() == user) return true;
        }
        return false;
    }

    // =================================================================== 다인용 대기실

    private synchronized void openLobby(ClientHandler user, Message msg) {
        GameType type = GameType.parse(msg.get("game"));
        ChatRoom room = roomFor(user, msg);
        if (!registry.supports(type) || type.isOneOnOne()) {
            user.sendError("다인용 게임이 아닙니다.");
            return;
        }
        if (room == null) {
            user.sendError("채팅방에 먼저 입장하세요.");
            return;
        }
        if (lobbies.containsKey(room.getId())) {
            user.sendError("이 방에는 이미 대기실이 열려 있습니다.");
            return;
        }
        if (sessionRooms.containsValue(room) && hasMultiGameIn(room)) {
            user.sendError("이 방에서 다인용 게임이 진행 중입니다.");
            return;
        }
        if (user.isInGame() || hasPendingInvite(user)) {
            user.sendError("진행 중인 게임이나 초대가 있습니다.");
            return;
        }
        if (room.members().size() < type.minPlayers()) { // 다시 접속을 기다리는 사람은 빼고 센다
            user.sendError(type.displayName() + "은(는) 최소 " + type.minPlayers() + "명이 필요합니다.");
            return;
        }
        Lobby lobby = new Lobby(nextId("L"), type, room, user);
        lobbies.put(room.getId(), lobby);
        lobby.expiry = schedule(() -> closeLobby(lobby, "시간이 지나 대기실이 닫혔습니다.", null), LOBBY_EXPIRE_MS);
        room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId())
                .put("text", user.nickname() + " 님이 [" + type.displayName() + "] 대기실을 열었습니다. 참가하세요!"));
        room.broadcast(lobby.stateMessage());
    }

    private synchronized void joinLobby(ClientHandler user, Message msg) {
        Lobby lobby = findLobby(msg.get("lobbyId"));
        if (lobby == null || !user.isIn(lobby.room)) {
            user.sendError("참가할 수 없는 대기실입니다.");
            return;
        }
        if (user.isInGame() || hasPendingInvite(user)) {
            user.sendError("진행 중인 게임이나 초대가 있습니다.");
            return;
        }
        if (lobby.isFull()) {
            user.sendError("대기실 인원이 가득 찼습니다.");
            return;
        }
        if (lobby.players.add(user)) {
            lobby.room.broadcast(lobby.stateMessage());
        }
    }

    private synchronized void leaveLobby(ClientHandler user, Message msg) {
        Lobby lobby = findLobby(msg.get("lobbyId"));
        if (lobby != null) removeFromLobby(lobby, user);
    }

    private void removeFromLobby(Lobby lobby, ClientHandler user) {
        if (lobby.host == user) {
            closeLobby(lobby, "방장이 대기실을 닫았습니다.", user);
        } else if (lobby.players.remove(user)) {
            lobby.room.broadcast(lobby.stateMessage());
            user.send(lobby.stateMessage()); // 방을 나간 사용자도 대기실 창을 갱신하도록
        }
    }

    private synchronized void startLobby(ClientHandler user, Message msg) {
        Lobby lobby = findLobby(msg.get("lobbyId"));
        if (lobby == null || lobby.host != user) {
            user.sendError("대기실 호스트만 시작할 수 있습니다.");
            return;
        }
        List<Participant> players = new ArrayList<>();
        for (ClientHandler p : lobby.players) {
            if (p.isIn(lobby.room) && !p.isInGame()) players.add(p);
        }
        if (players.size() < lobby.type.minPlayers()) {
            user.sendError("최소 " + lobby.type.minPlayers() + "명이 모여야 시작할 수 있습니다.");
            return;
        }
        closeLobby(lobby, "STARTED", null);
        startSession(lobby.type, players, lobby.room);
    }

    private void closeLobby(Lobby lobby, String reason, ClientHandler alsoNotify) {
        if (lobbies.get(lobby.room.getId()) != lobby) return;
        lobbies.remove(lobby.room.getId());
        if (lobby.expiry != null) lobby.expiry.cancel();
        Message closed = Message.of(MessageType.LOBBY_CLOSED).put("lobbyId", lobby.id)
                .put("roomId", lobby.room.getId()).put("reason", reason);
        Set<ClientHandler> targets = new LinkedHashSet<>(lobby.room.members());
        targets.addAll(lobby.players);
        if (alsoNotify != null) targets.add(alsoNotify);
        for (ClientHandler c : targets) c.send(closed);
    }

    private Lobby findLobby(String lobbyId) {
        for (Lobby l : lobbies.values()) {
            if (l.id.equals(lobbyId)) return l;
        }
        return null;
    }

    private Lobby findLobbyOf(ClientHandler user) {
        for (Lobby l : lobbies.values()) {
            if (l.players.contains(user)) return l;
        }
        return null;
    }

    private boolean hasMultiGameIn(ChatRoom room) {
        for (Map.Entry<String, ChatRoom> e : sessionRooms.entrySet()) {
            GameSession s = sessions.get(e.getKey());
            if (e.getValue() == room && s != null && !s.getType().isOneOnOne()) return true;
        }
        return false;
    }

    // =================================================================== 세션 진행

    /** @param room 게임을 시작한 채팅방. 방 밖에서 친구끼리 하는 대결이면 null */
    private void startSession(GameType type, List<? extends Participant> players, ChatRoom room) {
        String id = nextId("G");
        List<Participant> list = new ArrayList<>(players);
        GameSession session = registry.create(type, id, list, this);
        sessions.put(id, session);
        sessionRooms.put(id, room);

        List<String> names = new ArrayList<>();
        for (Participant p : list) {
            names.add(p.nickname());
            if (p instanceof ClientHandler c) c.setGameSessionId(id);
        }
        Message start = Message.of(MessageType.GAME_START)
                .put("sessionId", id).put("game", type.name()).putList("players", names)
                .put("roomId", room == null ? -1 : room.getId());
        session.fillStartMessage(start);
        for (Participant p : list) p.send(start);

        Log.info("게임 시작 %s %s %s", id, type, names);
        if (room != null) {
            room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId())
                    .put("text", "[" + type.displayName() + "] " + String.join(" vs ", names) + " 게임이 시작되었습니다!"));
        }
        refreshMembers(list);
        session.start(); // 첫 상태를 받기 전에 게임 창이 떠 있어야 하므로 GAME_START보다 나중에 시작
    }

    private synchronized void action(ClientHandler user, Message msg) {
        GameSession session = sessions.get(msg.get("sessionId"));
        if (session == null || !session.getPlayers().contains(user)) {
            user.sendError("진행 중인 게임이 아닙니다.");
            return;
        }
        session.onAction(user, msg);
    }

    private synchronized void leaveGame(ClientHandler user, Message msg) {
        GameSession session = sessions.get(msg.get("sessionId"));
        if (session == null) { // 끝난 게임: 결과 창을 닫았다는 뜻. 그 게임 채팅에서만 빠진다
            leaveEndedChat(user, msg.get("sessionId"));
            return;
        }
        leaveSession(session, user);
    }

    private void leaveSession(GameSession session, ClientHandler user) {
        session.onPlayerLeft(user);
        if (session.getId().equals(user.getGameSessionId())) {
            user.setGameSessionId(null);
            refreshMembers(List.of(user));
        }
    }

    /** GameContext: 세션이 끝났을 때 */
    @Override
    public synchronized void finish(GameSession session, GameResult result) {
        if (sessions.remove(session.getId()) == null) return; // 이미 끝난 게임이면 전적이 두 번 쌓이지 않게
        ChatRoom room = sessionRooms.remove(session.getId());

        for (Participant p : session.getPlayers()) {
            if (p instanceof ClientHandler c && session.getId().equals(c.getGameSessionId())) {
                c.setGameSessionId(null);
            }
        }
        server.stats().record(session.getType(), result, room == null ? -1 : room.getId());

        List<String[]> rows = new ArrayList<>();
        result.outcomes().forEach((nick, outcome) -> rows.add(new String[]{nick, outcome}));
        Message end = Message.of(MessageType.GAME_END)
                .put("sessionId", session.getId()).put("game", session.getType().name())
                .putTable("results", rows).put("summary", result.summary())
                // 기권으로 한 명만 남았으면 대화할 상대가 없으므로 채팅 입력을 막게 한다
                .put("chatOpen", session.getActivePlayers().size() >= 2);
        for (Participant p : session.getPlayers()) p.send(end);

        for (Participant p : session.getSpectators()) p.send(end);
        // 기권하거나 나간 사람은 창을 이미 닫았으므로 끝난 뒤 대화 상대에서 뺀다
        endedChats.put(session.getId(), new EndedChat(session.getActivePlayers(), session.getSpectators()));

        Log.info("게임 종료 %s: %s", session.getId(), result.summary());
        if (room != null) {
            room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId())
                    .put("text", "[결과] [" + session.getType().displayName() + "] " + result.summary()));
        }
        refreshMembers(session.getPlayers());
    }

    /** GameContext: 게임 타이머 */
    @Override
    public Cancellable schedule(GameSession session, Runnable task, long delayMs) {
        return schedule(() -> {
            if (!session.isFinished()) task.run();
        }, delayMs);
    }

    private Cancellable schedule(Runnable task, long delayMs) {
        ScheduledFuture<?> f = scheduler.schedule(() -> {
            synchronized (GameManager.this) {
                try {
                    task.run();
                } catch (Exception e) {
                    Log.error("게임 타이머 작업 오류: %s", e);
                    e.printStackTrace();
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        return () -> f.cancel(false);
    }

    // =================================================================== 게임 중 채팅

    private static final DateTimeFormatter CHAT_TIME = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN);

    /** 게임 참가자끼리 하는 채팅. 관전자는 볼 수만 있다 */
    private synchronized void gameChat(ClientHandler user, Message msg) {
        String sessionId = msg.get("sessionId");
        GameSession session = sessions.get(sessionId);
        EndedChat ended = session == null ? endedChats.get(sessionId) : null;
        List<Participant> players;
        List<Participant> spectators;
        if (session != null) {
            players = session.getActivePlayers(); // 기권한 사람은 채팅을 주고받지 않는다
            spectators = session.getSpectators();
        } else if (ended != null) { // Java 17 호환: 같은 타입에 대한 instanceof 패턴은 21부터 됨
            players = ended.players();
            spectators = ended.spectators();
        } else {
            user.sendError("이미 끝난 게임입니다.");
            return;
        }
        if (!players.contains(user)) {
            user.sendError(spectators.contains(user) ? "관전 중에는 채팅을 볼 수만 있어요." : "진행 중인 게임이 아닙니다.");
            return;
        }
        String text = msg.get("text").strip();
        if (text.isEmpty()) return;
        if (text.length() > Protocol.GAME_CHAT_MAX_LENGTH) text = text.substring(0, Protocol.GAME_CHAT_MAX_LENGTH);
        Message chat = Message.of(MessageType.GAME_CHAT).put("sessionId", sessionId)
                .put("from", user.nickname()).put("text", text).put("time", LocalTime.now().format(CHAT_TIME));
        for (Participant p : players) p.send(chat);
        for (Participant p : spectators) p.send(chat);
    }

    // =================================================================== 관전

    /** 이 방에서 진행 중인 게임 목록: {게임 이름, 참가자(대표 한 명)} — 방 사람들에게 "관전하기" 버튼을 보여 주기 위한 것 */
    public synchronized List<String[]> roomGames(ChatRoom room) {
        List<String[]> rows = new ArrayList<>();
        for (Map.Entry<String, ChatRoom> e : sessionRooms.entrySet()) {
            if (e.getValue() != room) continue;
            GameSession session = sessions.get(e.getKey());
            if (session == null) continue;
            // 기권하거나 나간 사람은 빼야 "관전하기"가 그 사람을 대상으로 보내져 실패하지 않는다
            List<String> names = new ArrayList<>();
            for (Participant p : session.getActivePlayers()) names.add(p.nickname());
            if (names.isEmpty()) continue;
            rows.add(new String[]{session.getType().displayName(), names.get(0), String.join(", ", names)});
        }
        return rows;
    }

    /** 같은 채팅방 사람이 그 방에서 하고 있는 게임을 관전한다 */
    private synchronized void spectate(ClientHandler user, Message msg) {
        ChatRoom room = roomFor(user, msg);
        if (room == null) {
            user.sendError("채팅방에 먼저 입장하세요.");
            return;
        }
        String target = msg.get("target");
        ClientHandler player = server.users().find(target);
        GameSession session = player == null ? null : sessions.get(player.getGameSessionId());
        if (session == null || !player.isIn(room)) {
            user.sendError(target + " 님은 지금 게임 중이 아닙니다.");
            return;
        }
        if (sessionRooms.get(session.getId()) != room) {
            user.sendError("이 채팅방에서 시작한 게임만 관전할 수 있습니다.");
            return;
        }
        if (user.isInGame() || session.getPlayers().contains(user)) {
            user.sendError("게임 중에는 관전할 수 없습니다.");
            return;
        }
        if (!session.addSpectator(user)) {
            user.sendError("이미 관전 중인 게임입니다.");
            return;
        }
        List<String> names = new ArrayList<>();
        for (Participant p : session.getPlayers()) names.add(p.nickname());
        Message start = Message.of(MessageType.GAME_START)
                .put("sessionId", session.getId()).put("game", session.getType().name()).putList("players", names)
                .put("roomId", room.getId()).put("spectator", true);
        session.fillStartMessage(start);
        session.fillSpectateMessage(start);
        user.send(start);
        Log.info("관전 시작 %s: %s", session.getId(), user.nickname());
        sendSpectators(session);
    }

    private synchronized void stopSpectating(ClientHandler user, Message msg) {
        GameSession session = sessions.get(msg.get("sessionId"));
        if (session != null && session.removeSpectator(user)) sendSpectators(session);
        if (session == null) leaveEndedChat(user, msg.get("sessionId"));
    }

    /**
     * 끝난 게임의 채팅에서 빠진다 (결과 창을 닫았거나 연결이 끊김).
     * 참가자가 빠지면 남은 사람에게 알리고, 대화할 참가자가 한 명 이하로 남으면 입력을 막게 한다.
     */
    private void leaveEndedChat(ClientHandler user, String sessionId) {
        EndedChat ended = sessionId == null ? null : endedChats.get(sessionId);
        if (ended == null) return;
        ended.spectators().remove(user);
        if (!ended.players().remove(user)) return;
        boolean open = ended.players().size() >= 2;
        Message notice = Message.of(MessageType.GAME_CHAT).put("sessionId", sessionId)
                .put("from", "").put("text", user.nickname() + " 님이 나갔어요.")
                .put("time", LocalTime.now().format(CHAT_TIME))
                .put("notice", true).put("open", open);
        for (Participant p : ended.players()) p.send(notice);
        for (Participant p : ended.spectators()) p.send(notice);
        if (ended.players().isEmpty()) endedChats.remove(sessionId);
    }

    /** 관전자가 바뀌면 참가자와 관전자 모두에게 관전자 명단을 알린다 */
    private void sendSpectators(GameSession session) {
        List<String> names = new ArrayList<>();
        for (Participant p : session.getSpectators()) names.add(p.nickname());
        Message m = Message.of(MessageType.GAME_SPECTATORS).put("sessionId", session.getId()).putList("spectators", names);
        for (Participant p : session.getPlayers()) p.send(m);
        for (Participant p : session.getSpectators()) p.send(m);
    }

    /** 이 사용자가 관전 중인 게임에서 뺀다 (room이 null이 아니면 그 방의 게임만) */
    private void removeSpectator(ClientHandler user, ChatRoom room) {
        for (GameSession session : new ArrayList<>(sessions.values())) {
            if (room != null && sessionRooms.get(session.getId()) != room) continue;
            if (session.removeSpectator(user)) sendSpectators(session);
        }
    }

    // =================================================================== 퇴장 / 연결 끊김

    /** 방에 새로 들어온 사람에게 그 방에 열려 있는 대기실 상태를 보내 준다 */
    public synchronized void sendLobbyState(ClientHandler user, ChatRoom room) {
        Lobby lobby = lobbies.get(room.getId());
        if (lobby != null) user.send(lobby.stateMessage());
    }

    /** RoomManager 퇴장 리스너: 대기실과 그 방 게임의 관전에서도 빼 준다. 진행 중인 게임은 그대로 계속한다. */
    public synchronized void onRoomLeave(ClientHandler user, ChatRoom room) {
        Lobby lobby = lobbies.get(room.getId());
        if (lobby != null) removeFromLobby(lobby, user);
        removeSpectator(user, room);
    }

    /** 연결이 끊긴 사용자: 초대 취소, 대기실 퇴장, 게임 기권 처리 */
    public synchronized void onDisconnect(ClientHandler user) {
        for (Invite inv : new ArrayList<>(invites.values())) {
            if (inv.from() == user || inv.to() == user) {
                invites.remove(inv.id());
                inv.timer().cancel();
                sendInviteResult(inv, "CANCELLED");
            }
        }
        Lobby lobby = findLobbyOf(user);
        if (lobby != null) removeFromLobby(lobby, user);
        removeSpectator(user, null);
        for (String endedId : new ArrayList<>(endedChats.keySet())) leaveEndedChat(user, endedId);

        GameSession session = sessions.get(user.getGameSessionId());
        if (session != null) leaveSession(session, user);
    }

    // =================================================================== util

    private void refreshMembers(List<? extends Participant> players) {
        Set<ChatRoom> rooms = new LinkedHashSet<>();
        for (Participant p : players) {
            if (p instanceof ClientHandler c) rooms.addAll(c.getRooms());
        }
        for (ChatRoom r : rooms) server.rooms().broadcastMembers(r);
    }

    private String nextId(String prefix) {
        return prefix + (++sequence);
    }
}
