package playtalk.server.room;

import playtalk.common.Message;
import playtalk.common.MessageType;
import playtalk.common.Protocol;
import playtalk.server.ClientHandler;
import playtalk.server.Log;
import playtalk.server.MessageRouter;
import playtalk.server.PlayTalkServer;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * 채팅방 생성/입장/퇴장과 채팅 메시지 전달.
 *
 * <p>잠금 순서 규칙: RoomManager의 잠금을 잡은 상태에서는 다른 매니저(GameManager 등)를 호출하지 않는다.
 * 다른 매니저에 알려야 할 일은 잠금을 푼 뒤 {@link #addLeaveListener 퇴장 리스너}로 전달한다.
 */
public class RoomManager {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("a h:mm", Locale.KOREAN);

    /** 한 번에 불러오는 이전 대화 개수 */
    private static final int HISTORY_LIMIT = 50;

    private final PlayTalkServer server;
    private final Map<Integer, ChatRoom> rooms = new LinkedHashMap<>();
    private final List<BiConsumer<ClientHandler, ChatRoom>> leaveListeners = new CopyOnWriteArrayList<>();
    private int nextId = 1;
    private final RoomStore store;
    /** 서버가 꺼지는 중이면 true: 연결이 끊겨도 방에서 빼지 않는다 (마지막 사람이 빠져 방이 폭파되는 것을 막는다) */
    private volatile boolean shuttingDown;

    /** 서버를 끄기 시작할 때 호출 */
    public void beginShutdown() {
        shuttingDown = true;
    }

    /**
     * 저장된 채팅방을 불러온다. 서버가 꺼질 때 방에 있던 사람들은 "다시 접속하기를 기다리는 참여자"로 남아 있다가,
     * 다시 로그인하면 자동으로 그 방에 들어온다 ({@link #restoreRooms}).
     */
    public RoomManager(PlayTalkServer server, RoomStore store) {
        this.server = server;
        this.store = store;
        for (RoomStore.Saved s : store.load()) {
            rooms.put(s.id(), new ChatRoom(s.id(), s.title(), s.max(), s.owner(), s.salt(), s.hash()));
            nextId = Math.max(nextId, s.id() + 1);
        }
        int waiting = 0;
        for (Map.Entry<Integer, List<String>> e : store.loadMembers().entrySet()) {
            ChatRoom room = rooms.get(e.getKey());
            if (room == null) continue;
            for (String nickname : e.getValue()) {
                if (server.accounts().exists(nickname) && !room.isFull()) {
                    room.addAway(nickname);
                    waiting++;
                }
            }
        }
        if (waiting > 0) Log.info("다시 접속하면 방으로 돌아갈 참여자 %d명", waiting);
        // 목록 파일이 지워졌어도 예전 대화 파일과 번호가 겹치지 않게 한다
        nextId = Math.max(nextId, server.chatHistory().maxRoomId() + 1);
        if (!rooms.isEmpty()) Log.info("저장된 채팅방 %d개 불러옴", rooms.size());
    }

    /** 잠금을 잡은 상태에서 호출: 채팅방 목록을 파일에 저장 */
    private void saveRooms() {
        store.save(rooms.values());
    }

    public void registerHandlers(MessageRouter router) {
        router.on(MessageType.ROOM_CREATE, this::handleCreate);
        router.on(MessageType.ROOM_JOIN, this::handleJoin);
        router.on(MessageType.ROOM_LEAVE, this::handleLeave);
        router.on(MessageType.ROOM_DELETE, this::handleDelete);
        router.on(MessageType.ROOM_KICK, this::handleKick);
        router.on(MessageType.CHAT, this::handleChat);
        router.on(MessageType.CHAT_HISTORY_REQUEST, this::handleHistory);
        router.on(MessageType.CHAT_READ, this::handleRead);
        router.on(MessageType.TYPING, this::handleTyping);
    }

    /** 사용자가 방을 나갈 때(연결 끊김 포함) 호출될 리스너. 잠금 밖에서 호출된다. */
    public void addLeaveListener(BiConsumer<ClientHandler, ChatRoom> listener) {
        leaveListeners.add(listener);
    }

    // ------------------------------------------------------------------ handlers

    private void handleCreate(ClientHandler user, Message msg) {
        String title = msg.get("title").trim();
        int max = msg.getInt("max", Protocol.ROOM_MAX_USERS);
        if (title.isEmpty() || title.length() > Protocol.ROOM_TITLE_MAX_LENGTH) {
            fail(user, "방 제목은 1~" + Protocol.ROOM_TITLE_MAX_LENGTH + "자로 입력하세요.");
            return;
        }
        if (max < Protocol.ROOM_MIN_USERS || max > Protocol.ROOM_MAX_USERS) {
            fail(user, "최대 인원은 " + Protocol.ROOM_MIN_USERS + "~" + Protocol.ROOM_MAX_USERS + "명으로 설정하세요.");
            return;
        }
        boolean secret = msg.getBoolean("secret");
        String[] saltAndHash = null;
        if (secret) {
            String password = msg.get("password");
            String problem = Protocol.validateRoomPassword(password);
            if (problem != null) {
                fail(user, problem);
                return;
            }
            saltAndHash = RoomPassword.create(password);
        }
        ChatRoom room;
        synchronized (this) {
            room = secret
                    ? new ChatRoom(nextId++, title, max, user.nickname(), saltAndHash[0], saltAndHash[1])
                    : new ChatRoom(nextId++, title, max, user.nickname());
            rooms.put(room.getId(), room);
            room.add(user);
            user.addRoom(room);
            saveRooms();
        }
        Log.info("방 생성 #%d '%s' (%s, 최대 %d명, 방장 %s)", room.getId(), title,
                secret ? "비밀방" : "공개방", max, user.nickname());
        afterJoin(user, room); // GameManager를 호출하므로 잠금 밖에서
    }

    private void handleJoin(ClientHandler user, Message msg) {
        int roomId = msg.getInt("roomId", -1);
        ChatRoom target;
        synchronized (this) {
            target = rooms.get(roomId);
            if (target == null) {
                fail(user, "존재하지 않는 채팅방입니다.");
                return;
            }
            if (user.isIn(target)) {
                return; // 이미 참여 중 (화면 전환은 클라이언트가 한다)
            }
            // 비밀방은 비밀번호가 맞아야 들어갈 수 있다 (방장 본인은 비밀번호를 이미 알고 있으므로 건너뛴다)
            if (target.isSecret() && !user.nickname().equals(target.getOwner())
                    && !target.checkPassword(msg.get("password"))) {
                fail(user, msg.get("password").isEmpty() ? "비밀 채팅방이에요. 비밀번호를 입력하세요." : "비밀번호가 맞지 않습니다.");
                return;
            }
            if (target.isFull()) {
                fail(user, "채팅방 인원이 가득 찼습니다. (" + target.size() + "/" + target.getMaxUsers() + ")");
                return;
            }
            target.add(user);
            user.addRoom(target);
            saveRooms();
        }
        afterJoin(user, target);
    }

    /** 메시지의 roomId에 해당하는, 내가 참여 중인 방. roomId가 없고 참여 중인 방이 하나뿐이면 그 방. */
    private static ChatRoom roomOf(ClientHandler user, Message msg) {
        List<ChatRoom> mine = user.getRooms();
        int id = msg.getInt("roomId", -1);
        for (ChatRoom r : mine) {
            if (r.getId() == id) return r;
        }
        return id < 0 && mine.size() == 1 ? mine.get(0) : null;
    }

    /**
     * 방장만 채팅방을 없앨 수 있다. 다른 참여자가 있으면 모두 내보내는 "방 폭파"가 된다.
     * 내보내진 사람에게는 ROOM_DESTROYED, 방장 본인에게는 (방 안에 있었다면) ROOM_LEFT를 보낸다.
     */
    private void handleDelete(ClientHandler user, Message msg) {
        int roomId = msg.getInt("roomId", -1);
        ChatRoom room;
        List<ClientHandler> removed = new ArrayList<>();
        synchronized (this) {
            room = rooms.get(roomId);
            if (room == null) {
                user.sendError("존재하지 않는 채팅방입니다.");
                return;
            }
            if (!user.nickname().equals(room.getOwner())) {
                user.sendError("방장만 채팅방을 삭제하거나 폭파할 수 있습니다.");
                return;
            }
            for (ClientHandler m : room.members()) {
                room.remove(m);
                m.removeRoom(room);
                removed.add(m);
            }
            room.clearAway();
            rooms.remove(roomId);
            saveRooms();
        }
        server.chatHistory().closeRoom(roomId);
        int others = (int) removed.stream().filter(m -> m != user).count();
        Log.info("방 %s #%d '%s' (방장 %s, 내보낸 사람 %d명)", others > 0 ? "폭파" : "삭제",
                roomId, room.getTitle(), user.nickname(), others);
        for (ClientHandler m : removed) {
            if (m == user) {
                m.send(Message.of(MessageType.ROOM_LEFT).put("roomId", roomId));
            } else {
                m.send(Message.of(MessageType.ROOM_DESTROYED).put("roomId", roomId).put("title", room.getTitle()));
            }
            for (BiConsumer<ClientHandler, ChatRoom> l : leaveListeners) l.accept(m, room);
        }
        broadcastRoomList();
    }

    /** 방장이 참여자를 강제퇴장시킨다 (공개방, 비밀방 모두). 방장 자신은 대상이 될 수 없다 */
    private void handleKick(ClientHandler user, Message msg) {
        ChatRoom room = roomOf(user, msg);
        if (room == null) {
            user.sendError("채팅방에 먼저 입장하세요.");
            return;
        }
        String targetName = msg.get("target");
        ClientHandler target;
        synchronized (this) {
            if (!user.isIn(room)) return;
            if (!user.nickname().equals(room.getOwner())) {
                user.sendError("방장만 강제퇴장시킬 수 있습니다.");
                return;
            }
            if (targetName.equals(user.nickname())) {
                user.sendError("자기 자신은 강제퇴장시킬 수 없습니다. 나가려면 '나가기'를 누르세요.");
                return;
            }
            target = room.find(targetName);
            if (target == null && !room.removeAway(targetName)) { // 다시 접속을 기다리는 사람도 내보낼 수 있다
                user.sendError("그 사람은 이 방에 없습니다.");
                return;
            }
            if (target != null) {
                room.remove(target);
                target.removeRoom(room);
            }
            saveRooms();
        }
        Log.info("강제퇴장 #%d '%s': %s (방장 %s)", room.getId(), room.getTitle(), targetName, user.nickname());
        if (target != null) {
            target.send(Message.of(MessageType.ROOM_KICKED).put("roomId", room.getId()).put("title", room.getTitle()));
        }
        room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId())
                .put("text", targetName + " 님이 방장에 의해 강제퇴장되었습니다."));
        broadcastMembers(room);
        broadcastRoomList();
        if (target != null) {
            for (BiConsumer<ClientHandler, ChatRoom> l : leaveListeners) l.accept(target, room);
        }
    }

    private void handleLeave(ClientHandler user, Message msg) {
        if (msg.has("roomId")) {
            leave(user, roomOf(user, msg), msg.get("newOwner").trim());
        } else {
            leaveAll(user);
        }
    }

    private void handleChat(ClientHandler user, Message msg) {
        ChatRoom room = roomOf(user, msg);
        if (room == null) {
            user.sendError("채팅방에 먼저 입장하세요.");
            return;
        }
        String text = msg.get("text");
        if (text.isBlank()) return;
        if (text.length() > Protocol.CHAT_MAX_LENGTH) {
            text = text.substring(0, Protocol.CHAT_MAX_LENGTH);
        }
        String time = LocalTime.now().format(TIME_FMT);
        long seq = server.chatHistory().add(room.getId(), room.getTitle(), user.nickname(), text, time);
        room.markRead(user.nickname(), seq); // 보낸 사람은 자기 메시지를 읽은 것으로 친다
        room.broadcast(Message.of(MessageType.CHAT)
                .put("roomId", room.getId())
                .put("seq", seq)
                .put("from", user.nickname())
                .put("text", text)
                .put("time", time));
    }

    /**
     * 입력 중 표시: 같은 방의 다른 사람에게 그대로 전달한다 (서버는 상태를 기억하지 않는다).
     * 클라이언트는 입력하는 동안 몇 초마다 typing=true를 다시 보내고, 받는 쪽은 한동안 소식이 없으면 표시를 지운다.
     */
    private void handleTyping(ClientHandler user, Message msg) {
        ChatRoom room = roomOf(user, msg);
        if (room == null) return;
        Message typing = Message.of(MessageType.TYPING).put("roomId", room.getId())
                .put("nickname", user.nickname()).put("typing", msg.getBoolean("typing"));
        for (ClientHandler m : room.members()) {
            if (m != user) m.send(typing);
        }
    }

    /** 읽음 표시: 이 방의 seq번 메시지까지 읽었다 */
    private void handleRead(ClientHandler user, Message msg) {
        ChatRoom room = roomOf(user, msg);
        if (room == null) return;
        long seq = Math.min(msg.getLong("seq", 0), server.chatHistory().lastSeq(room.getId()));
        if (seq > 0 && room.markRead(user.nickname(), seq)) room.broadcast(room.readMessage());
    }

    /** 방에 들어온 사람이 요청하면, 들어오기 전까지의 이전 대화를 보내 준다 */
    private void handleHistory(ClientHandler user, Message msg) {
        ChatRoom room = roomOf(user, msg);
        if (room == null) return;
        List<String[]> rows = new ArrayList<>();
        for (ChatHistory.Entry e : server.chatHistory().recent(room.getId(), msg.getLong("upTo", 0), HISTORY_LIMIT)) {
            rows.add(new String[]{e.from(), e.text(), e.time()});
        }
        user.send(Message.of(MessageType.CHAT_HISTORY).put("roomId", room.getId()).putTable("messages", rows));
    }

    // ------------------------------------------------------------------ join / leave

    private void afterJoin(ClientHandler user, ChatRoom room) {
        afterJoin(user, room, false);
    }

    /** @param restored 클라이언트나 서버가 꺼졌다가 다시 로그인해 원래 방으로 돌아온 경우 */
    private void afterJoin(ClientHandler user, ChatRoom room, boolean restored) {
        long upToNow = server.chatHistory().lastSeq(room.getId()); // 이 번호까지가 "들어오기 전 대화"
        user.send(Message.of(MessageType.ROOM_JOINED)
                .put("roomId", room.getId())
                .put("title", room.getTitle())
                .put("max", room.getMaxUsers())
                .put("owner", room.getOwner())
                .put("secret", room.isSecret())
                .put("history", server.chatHistory().recent(room.getId(), upToNow, HISTORY_LIMIT).size())
                .put("historyUpTo", upToNow)
                .put("restored", restored));
        server.games().sendLobbyState(user, room); // 이미 열려 있는 대기실이 있으면 알려 준다
        user.send(room.readMessage()); // 지금까지의 읽음 상태
        room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId()).put("text",
                user.nickname() + (restored ? " 님이 다시 접속했습니다." : " 님이 입장했습니다.")));
        broadcastMembers(room);
        broadcastRoomList();
    }

    /**
     * 로그인 직후 호출: 클라이언트나 서버가 꺼지기 전에 참여하고 있던 방들에 자동으로 다시 들어간다.
     * @return 다시 들어간 방 수
     */
    public int restoreRooms(ClientHandler user) {
        List<ChatRoom> back = new ArrayList<>();
        synchronized (this) {
            for (ChatRoom r : rooms.values()) {
                if (r.removeAway(user.nickname())) {
                    r.add(user);
                    user.addRoom(r);
                    back.add(r);
                }
            }
        }
        for (ChatRoom r : back) afterJoin(user, r, true);
        if (!back.isEmpty()) Log.info("%s 님이 채팅방 %d개로 돌아옴", user.nickname(), back.size());
        return back.size();
    }

    /**
     * 클라이언트가 꺼졌을 때(창 닫기, 로그아웃, 연결 끊김): 방에서 빼지 않고 "오프라인" 참여자로 남긴다.
     * 그래서 혼자 있던 방도 사라지지 않고, 방장도 그대로다. 다시 로그인하면 {@link #restoreRooms}로 돌아온다.
     */
    public void goOffline(ClientHandler user) {
        if (shuttingDown) return;
        List<ChatRoom> left = new ArrayList<>();
        synchronized (this) {
            for (ChatRoom r : user.getRooms()) {
                r.remove(user);
                r.addAway(user.nickname());
                user.removeRoom(r);
                left.add(r);
            }
            if (!left.isEmpty()) saveRooms();
        }
        for (ChatRoom r : left) {
            r.broadcast(Message.of(MessageType.SYSTEM).put("roomId", r.getId()).put("text", user.nickname() + " 님의 접속이 끊겼습니다."));
            broadcastMembers(r);
            for (BiConsumer<ClientHandler, ChatRoom> l : leaveListeners) l.accept(user, r);
        }
    }

    /** 참여 중인 모든 방에서 나간다 (회원 탈퇴, ROOM_LEAVE에 roomId가 없을 때) */
    public void leaveAll(ClientHandler user) {
        if (shuttingDown) return;
        for (ChatRoom r : user.getRooms()) leave(user, r);
    }

    /** 그 방에서 그냥 나간다 (방장이면 다음에 들어온 사람이 방장이 된다) */
    public void leave(ClientHandler user, ChatRoom room) {
        leave(user, room, "");
    }

    /**
     * 그 방에서 나간다. 방장이 나가면 남은 사람에게 넘긴다.
     * 방장이 {@code requestedOwner}로 사람을 지정했으면 그 사람이, 지정하지 않았으면 방장 다음으로
     * 먼저 들어온 사람이 새 방장이 된다. 지정한 사람이 방에 없으면 나가지 않고 오류만 알린다.
     * 마지막 사람이 나가 방이 비면 방은 폭파(삭제)된다. 서버를 끌 때는 사람을 빼지 않으므로 방이 그대로 남는다.
     */
    private void leave(ClientHandler user, ChatRoom room, String requestedOwner) {
        if (room == null) return;
        boolean empty;
        boolean destroyed = false;
        String newOwner = null;
        boolean designated = false;
        synchronized (this) {
            if (!user.isIn(room)) return;
            boolean wasOwner = user.nickname().equals(room.getOwner());
            String chosen = null;
            if (!requestedOwner.isEmpty()) {
                if (!wasOwner) {
                    user.sendError("방장만 다음 방장을 지정할 수 있습니다.");
                    return;
                }
                // 다시 접속을 기다리는 사람도 방장으로 지정할 수 있다
                boolean present = room.find(requestedOwner) != null || room.isAway(requestedOwner);
                if (!present || requestedOwner.equals(user.nickname())) {
                    user.sendError("방장으로 지정한 사람이 이 방에 없습니다.");
                    return;
                }
                chosen = requestedOwner;
            }
            room.remove(user);
            user.removeRoom(room);
            empty = room.size() == 0;
            if (empty) { // 마지막 사람이 나가면 방이 폭파된다
                rooms.remove(room.getId());
                destroyed = true;
            }
            if (!empty && wasOwner) {
                newOwner = chosen != null ? chosen : room.successor();
                designated = chosen != null;
                room.setOwner(newOwner);
            }
            saveRooms();
        }
        user.send(Message.of(MessageType.ROOM_LEFT).put("roomId", room.getId()));
        if (destroyed) {
            server.chatHistory().closeRoom(room.getId());
            Log.info("방 폭파 #%d '%s' (마지막 사람 %s 퇴장)", room.getId(), room.getTitle(), user.nickname());
        }
        if (!empty) {
            room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId()).put("text", user.nickname() + " 님이 퇴장했습니다."));
            if (newOwner != null) {
                String text = designated
                        ? user.nickname() + " 님이 " + newOwner + " 님을 새 방장으로 지정했습니다."
                        : newOwner + " 님이 새 방장이 되었습니다.";
                room.broadcast(Message.of(MessageType.SYSTEM).put("roomId", room.getId()).put("text", text));
            }
            broadcastMembers(room);
        }
        broadcastRoomList();
        for (BiConsumer<ClientHandler, ChatRoom> l : leaveListeners) {
            l.accept(user, room);
        }
    }

    // ------------------------------------------------------------------ broadcast

    /** 참여자가 바뀌거나 게임이 시작·종료될 때 호출. 접속이 끊긴 사람도 자리가 남아 있으므로 목록에 넣는다 */
    public void broadcastMembers(ChatRoom room) {
        if (room == null) return;
        List<String[]> rows = new ArrayList<>();
        for (ClientHandler m : room.members()) {
            rows.add(new String[]{m.nickname(), m.isInGame() ? Protocol.STATUS_IN_GAME : Protocol.STATUS_IDLE});
        }
        for (String name : room.awayNames()) {
            rows.add(new String[]{name, Protocol.STATUS_OFFLINE});
        }
        room.broadcast(Message.of(MessageType.ROOM_MEMBERS)
                .put("roomId", room.getId())
                .put("owner", room.getOwner())
                .putTable("members", rows)
                .putTable("games", server.games().roomGames(room)));
    }

    public Message roomListMessage() {
        List<String[]> rows = new ArrayList<>();
        synchronized (this) {
            for (ChatRoom r : rooms.values()) {
                rows.add(new String[]{
                        String.valueOf(r.getId()), r.getTitle(),
                        String.valueOf(r.size()), String.valueOf(r.getMaxUsers()), r.getOwner(),
                        String.valueOf(r.isSecret())});
            }
        }
        return Message.of(MessageType.ROOM_LIST).putTable("rooms", rows);
    }

    public void broadcastRoomList() {
        server.broadcastAll(roomListMessage());
    }

    private void fail(ClientHandler user, String reason) {
        user.send(Message.of(MessageType.ROOM_FAIL).put("reason", reason));
    }
}
