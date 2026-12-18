package playtalk;

import playtalk.common.*;
import playtalk.server.PlayTalkServer;
import java.io.*; import java.net.*; import java.nio.file.*; import java.util.*; import java.util.concurrent.*;

/**
 * 서버 통합 테스트 (JUnit 없이 main으로 실행).
 * 가짜 클라이언트 5명을 소켓으로 접속시켜 회원가입, 로그인, 친구, 채팅방, 채팅, 초대, 틱택토, 가위바위보,
 * 시간 맞추기(다인용), 연결 끊김, 방장 위임까지 실제 프로토콜로 검사한다.
 *
 * <pre>
 *   javac -encoding UTF-8 -d out/test -cp out/classes src/test/java/playtalk/ServerSmokeTest.java
 *   java -cp out/classes:out/test playtalk.ServerSmokeTest
 * </pre>
 * 서버 코드를 고친 뒤 push 전에 한 번씩 돌려 보세요. (약 15초 소요)
 */
public class ServerSmokeTest {
  static int fails=0;
  static void check(boolean c, String what){ System.out.println((c?"PASS ":"FAIL ")+what); if(!c) fails++; }
  static class C {
    String name; Socket s; BufferedReader in; PrintWriter out; BlockingQueue<Message> q=new LinkedBlockingQueue<>(); List<Message> seen=new ArrayList<>();
    C(String n,int port) throws Exception { name=n; s=new Socket("127.0.0.1",port); in=new BufferedReader(new InputStreamReader(s.getInputStream(),"UTF-8")); out=new PrintWriter(new OutputStreamWriter(s.getOutputStream(),"UTF-8"),true);
      Thread t=new Thread(()->{try{String l;while((l=in.readLine())!=null)q.add(Message.decode(l));}catch(Exception e){}}); t.setDaemon(true); t.start(); }
    void send(Message m){ out.println(m.encode()); }
    /** 회원가입 후 로그인 */
    void join(String nick) throws Exception { send(Message.of(MessageType.REGISTER).put("nickname",nick).put("password","pw"+nick)); await(MessageType.REGISTER_OK); login(nick); }
    void login(String nick) throws Exception { send(Message.of(MessageType.LOGIN).put("nickname",nick).put("password","pw"+nick)); await(MessageType.LOGIN_OK); }
    Message await(MessageType t) throws Exception { return await(t, m->true); }
    Message await(MessageType t, java.util.function.Predicate<Message> p) throws Exception {
      for(Iterator<Message> it=seen.iterator(); it.hasNext();){ Message m=it.next(); if(m.getType()==t && p.test(m)){ it.remove(); return m; } }
      long end=System.currentTimeMillis()+20000;
      while(System.currentTimeMillis()<end){ Message m=q.poll(200,TimeUnit.MILLISECONDS); if(m==null) continue; if(m.getType()==t && p.test(m)) return m; seen.add(m); }
      throw new RuntimeException(name+" timeout waiting "+t+" seen="+seen);
    }
  }
  public static void main(String[] args) throws Exception {
    Path data=Files.createTempDirectory("pt");
    PlayTalkServer srv=new PlayTalkServer(19090,data);
    new Thread(()->{try{srv.start();}catch(Exception e){}}).start(); Thread.sleep(500);
    // escaping roundtrip
    Message rt=Message.decode(Message.of(MessageType.CHAT).put("text","a\tb\nc\\d=e").encode());
    check(rt.get("text").equals("a\tb\nc\\d=e"),"message escape roundtrip");
    check(Emoticons.split("hi :smile: yo :nope:").size()==3,"emoticon split");

    C a=new C("A",19090), b=new C("B",19090), c=new C("C",19090), d=new C("D",19090);
    // 회원가입 / 로그인
    b.send(Message.of(MessageType.LOGIN).put("nickname","Alex").put("password","pwAlex")); check(b.await(MessageType.LOGIN_FAIL).get("reason").contains("가입되지 않은"),"login before register rejected");
    b.send(Message.of(MessageType.ROOM_CREATE).put("title","x").put("max",2)); check(b.await(MessageType.ERROR).get("text").contains("로그인"),"request before login rejected");
    a.send(Message.of(MessageType.REGISTER).put("nickname","Alex").put("password","12")); check(a.await(MessageType.REGISTER_FAIL).get("reason").contains("4~20"),"short password rejected");
    a.join("Alex"); check(true,"register + login Alex");
    b.send(Message.of(MessageType.REGISTER).put("nickname","Alex").put("password","other1")); check(b.await(MessageType.REGISTER_FAIL).get("reason").contains("이미 가입"),"duplicate account rejected");
    b.send(Message.of(MessageType.LOGIN).put("nickname","Alex").put("password","wrong1")); check(b.await(MessageType.LOGIN_FAIL).get("reason").contains("비밀번호"),"wrong password rejected");
    b.send(Message.of(MessageType.LOGIN).put("nickname","Alex").put("password","pwAlex")); check(b.await(MessageType.LOGIN_FAIL).get("reason").contains("이미 접속"),"double login rejected");
    String acc=Files.readString(data.resolve("accounts.csv")); check(acc.contains("Alex,") && !acc.contains("pwAlex"),"account saved, password hashed");
    b.join("민수"); c.join("지은"); d.join("Dana");
    Message ul=a.await(MessageType.USER_LIST, m->m.getList("users").size()==4); check(ul!=null,"user list has 4");

    a.send(Message.of(MessageType.ROOM_CREATE).put("title","게임방").put("max",3));
    Message j=a.await(MessageType.ROOM_JOINED); int rid=j.getInt("roomId",-1); check(rid>0 && j.get("owner").equals("Alex"),"room created, owner Alex");
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rid)); b.await(MessageType.ROOM_JOINED);
    c.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rid)); c.await(MessageType.ROOM_JOINED);
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rid)); Message rf=d.await(MessageType.ROOM_FAIL); check(rf.get("reason").contains("가득"),"full room rejected");
    Message rl=d.await(MessageType.ROOM_LIST, m->m.getTable("rooms").size()==1 && m.getTable("rooms").get(0)[2].equals("3")); check(rl!=null,"room list shows 3/3");

    b.send(Message.of(MessageType.CHAT).put("text","안녕 :smile: 반가워"));
    Message ch=c.await(MessageType.CHAT); check(ch.get("from").equals("민수") && ch.get("text").equals("안녕 :smile: 반가워"),"chat broadcast within room");
    d.send(Message.of(MessageType.CHAT).put("text","x")); check(d.await(MessageType.ERROR)!=null,"chat without room -> error");

    // invite outside room
    a.send(Message.of(MessageType.GAME_INVITE).put("target","Dana").put("game","TIC_TAC_TOE")); check(a.await(MessageType.ERROR).get("text").contains("같은 채팅방"),"invite outside room rejected");
    // TTT
    a.send(Message.of(MessageType.GAME_INVITE).put("target","민수").put("game","TIC_TAC_TOE"));
    a.await(MessageType.GAME_INVITE_RESULT, m->m.get("result").equals("PENDING"));
    Message inv=b.await(MessageType.GAME_INVITE); check(inv.get("from").equals("Alex"),"invite received");
    c.send(Message.of(MessageType.GAME_INVITE).put("target","민수").put("game","ROCK_PAPER_SCISSORS")); check(c.await(MessageType.ERROR).get("text").contains("다른 초대"),"double invite blocked");
    b.send(Message.of(MessageType.GAME_INVITE_REPLY).put("inviteId",inv.get("inviteId")).put("accept",true));
    Message gs=a.await(MessageType.GAME_START); b.await(MessageType.GAME_START); String sid=gs.get("sessionId");
    check(gs.get("x").equals("Alex") && gs.get("turn").equals("Alex"),"ttt start, Alex is X first");
    Message mem=c.await(MessageType.ROOM_MEMBERS, m->m.getTable("members").stream().filter(r->r[1].equals("IN_GAME")).count()==2); check(mem!=null,"members show IN_GAME");
    b.send(Message.of(MessageType.GAME_ACTION).put("sessionId",sid).put("cell",4)); check(b.await(MessageType.ERROR).get("text").contains("차례"),"out of turn rejected");
    int[] seq={0,3,1,4,2}; C[] who={a,b,a,b,a};
    for(int i=0;i<seq.length;i++){ who[i].send(Message.of(MessageType.GAME_ACTION).put("sessionId",sid).put("cell",seq[i])); final int cell=seq[i]; a.await(MessageType.GAME_STATE, m->m.getInt("last",-1)==cell); }
    Message end=b.await(MessageType.GAME_END); check(end.getTable("results").stream().anyMatch(r->r[0].equals("Alex")&&r[1].equals("WIN")),"ttt Alex wins top row");
    a.send(Message.of(MessageType.STATS_REQUEST)); Message st=a.await(MessageType.STATS); check(st.getInt("win",0)==1,"stats recorded win");
    check(Files.readString(data.resolve("stats.csv")).contains("Alex,TIC_TAC_TOE,1,0,0"),"stats saved to file");

    // RPS decline then accept + one times out
    a.send(Message.of(MessageType.GAME_INVITE).put("target","지은").put("game","ROCK_PAPER_SCISSORS"));
    Message inv2=c.await(MessageType.GAME_INVITE); c.send(Message.of(MessageType.GAME_INVITE_REPLY).put("inviteId",inv2.get("inviteId")).put("accept",false));
    check(a.await(MessageType.GAME_INVITE_RESULT, m->m.get("result").equals("DECLINED"))!=null,"invite declined");
    a.send(Message.of(MessageType.GAME_INVITE).put("target","지은").put("game","ROCK_PAPER_SCISSORS"));
    inv2=c.await(MessageType.GAME_INVITE); c.send(Message.of(MessageType.GAME_INVITE_REPLY).put("inviteId",inv2.get("inviteId")).put("accept",true));
    sid=a.await(MessageType.GAME_START).get("sessionId"); c.await(MessageType.GAME_START);
    a.send(Message.of(MessageType.GAME_ACTION).put("sessionId",sid).put("choice","ROCK"));
    c.await(MessageType.GAME_STATE, m->m.get("event").equals("CHOSEN"));
    c.send(Message.of(MessageType.GAME_ACTION).put("sessionId",sid).put("choice","SCISSORS"));
    end=c.await(MessageType.GAME_END); check(end.get("summary").contains("Alex 님 승리"),"rps rock beats scissors: "+end.get("summary"));

    // Timing multiplayer lobby with 3
    b.send(Message.of(MessageType.LOBBY_OPEN).put("game","TIMING"));
    Message ls=a.await(MessageType.LOBBY_STATE); String lid=ls.get("lobbyId"); check(ls.get("host").equals("민수"),"lobby opened by 민수");
    b.send(Message.of(MessageType.LOBBY_START).put("lobbyId",lid)); check(b.await(MessageType.ERROR).get("text").contains("최소"),"cannot start alone");
    a.send(Message.of(MessageType.LOBBY_JOIN).put("lobbyId",lid)); c.send(Message.of(MessageType.LOBBY_JOIN).put("lobbyId",lid));
    b.await(MessageType.LOBBY_STATE, m->m.getList("players").size()==3);
    b.send(Message.of(MessageType.LOBBY_START).put("lobbyId",lid));
    check(a.await(MessageType.LOBBY_CLOSED).get("reason").equals("STARTED"),"lobby closed on start");
    Message tgs=a.await(MessageType.GAME_START); sid=tgs.get("sessionId"); check(tgs.getList("players").size()==3,"timing has 3 players");
    a.await(MessageType.GAME_STATE, m->m.get("event").equals("RUNNING"));
    long tgt=tgs.getLong("target",5000); // 목표 시간 (서버 설정을 따른다)
    Thread.sleep(tgt-200); a.send(Message.of(MessageType.GAME_ACTION).put("sessionId",sid).put("action","STOP"));
    Thread.sleep(800); b.send(Message.of(MessageType.GAME_ACTION).put("sessionId",sid).put("action","STOP"));
    c.s.close(); // C disconnects mid-game
    final String tsid=sid; Message rev=a.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(tsid)&&m.get("event").equals("REVEAL"));
    System.out.println("   records: "+ rev.getTable("records").stream().map(Arrays::toString).toList());
    end=a.await(MessageType.GAME_END, m->m.get("sessionId").equals(tsid)); check(end.getTable("results").stream().anyMatch(r->r[0].equals("Alex")&&r[1].equals("WIN")),"timing closest wins: "+end.get("summary"));
    check(end.getTable("results").stream().anyMatch(r->r[0].equals("지은")&&r[1].equals("LOSS")),"disconnected player loses");
    a.seen.clear(); Message ul2=a.await(MessageType.USER_LIST, m->!m.getList("users").contains("지은")); check(ul2!=null,"disconnected user removed from list");
    // nickname reusable
    C e=new C("E",19090); Thread.sleep(300); e.login("지은"); check(true,"account can log in again after disconnect");
    // 클라이언트만 꺼진 사람은 방에 남아 있다가, 다시 로그인하면 돌아온다
    check(e.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==rid).getBoolean("restored"),"member returns to their room after closing the client");
    e.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",rid)); e.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==rid);
    // 혼자 있던 방장이 클라이언트를 꺼도 방이 사라지지 않는다
    e.send(Message.of(MessageType.ROOM_CREATE).put("title","혼자방").put("max",3)); int solo=e.await(MessageType.ROOM_JOINED, m->m.get("title").equals("혼자방")).getInt("roomId",-1);
    e.send(Message.of(MessageType.CHAT).put("roomId",solo).put("text","남아 있어야 해")); e.await(MessageType.CHAT, m->m.get("text").equals("남아 있어야 해"));
    d.q.clear(); d.seen.clear(); e.s.close(); d.await(MessageType.USER_LIST, m->!m.getList("users").contains("지은"));
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",solo)); d.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==solo);
    Message som=d.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==solo);
    check(som.get("owner").equals("지은") && som.getTable("members").stream().anyMatch(r->r[0].equals("지은") && r[1].equals("OFFLINE")),"room and owner stay when the only member closes the client");
    d.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",solo)); d.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==solo);
    e=new C("E",19090); Thread.sleep(300); e.login("지은");
    Message sob=e.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==solo); check(sob.getBoolean("restored") && sob.get("owner").equals("지은") && sob.getInt("history",0)==1,"owner gets the room and its chat back after logging in again");
    e.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",solo)); e.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==solo);
    d.seen.clear(); d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",solo)); check(d.await(MessageType.ROOM_FAIL).get("reason").contains("존재하지"),"pressing leave as the last member still removes the room");
    // owner transfer
    a.send(Message.of(MessageType.ROOM_LEAVE)); Message mm=b.await(MessageType.ROOM_MEMBERS, m->m.get("owner").equals("민수")); check(mm!=null,"owner transferred to 민수");
    // forfeit
    b.send(Message.of(MessageType.ROOM_LEAVE)); b.await(MessageType.ROOM_LEFT);

    // 여러 채팅방에 동시에 참여
    a.send(Message.of(MessageType.ROOM_CREATE).put("title","방A").put("max",3)); int ida=a.await(MessageType.ROOM_JOINED).getInt("roomId",-1);
    a.send(Message.of(MessageType.ROOM_CREATE).put("title","방B").put("max",3)); int idb=a.await(MessageType.ROOM_JOINED).getInt("roomId",-1);
    check(ida>0 && idb>0 && ida!=idb,"can create a second room while still in the first");
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",ida)); b.await(MessageType.ROOM_JOINED);
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",idb)); b.await(MessageType.ROOM_JOINED);
    a.send(Message.of(MessageType.CHAT).put("roomId",ida).put("text","A방 대화"));
    a.send(Message.of(MessageType.CHAT).put("roomId",idb).put("text","B방 대화"));
    Message ma=b.await(MessageType.CHAT, m->m.get("text").equals("A방 대화")); Message mb=b.await(MessageType.CHAT, m->m.get("text").equals("B방 대화"));
    check(ma.getInt("roomId",-1)==ida && mb.getInt("roomId",-1)==idb,"chat is delivered with the right roomId in each room");
    a.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",ida));
    check(b.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==ida && m.getTable("members").size()==1)!=null,"leaving one room keeps the other");
    a.send(Message.of(MessageType.CHAT).put("roomId",idb).put("text","아직 B방"));
    check(b.await(MessageType.CHAT, m->m.get("text").equals("아직 B방"))!=null,"still chatting in the second room");
    a.send(Message.of(MessageType.ROOM_LEAVE)); b.send(Message.of(MessageType.ROOM_LEAVE)); // roomId 없이 보내면 모든 방에서 나감
    check(b.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==idb)!=null,"ROOM_LEAVE without roomId leaves all rooms");

    // 비밀방: 비밀번호 검사, 목록 표시, 입장
    e.send(Message.of(MessageType.ROOM_CREATE).put("title","짧은비번").put("max",3).put("secret",true).put("password","12"));
    check(e.await(MessageType.ROOM_FAIL).get("reason").contains("4~20"),"secret room needs a valid password");
    a.send(Message.of(MessageType.ROOM_CREATE).put("title","비밀방").put("max",4).put("secret",true).put("password","pass1234"));
    Message sj=a.await(MessageType.ROOM_JOINED, m->m.get("title").equals("비밀방")); int sr=sj.getInt("roomId",-1);
    check(sr>0 && sj.getBoolean("secret") && sj.get("owner").equals("Alex"),"secret room created, owner enters without asking");
    check(d.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().anyMatch(r->r[1].equals("비밀방") && r[5].equals("true")))!=null,"room list marks the secret room");
    check(d.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().anyMatch(r->r[1].equals("게임방") && r[5].equals("false")))!=null,"public rooms are still listed as public");
    check(!Files.readString(data.resolve("rooms.tsv")).contains("pass1234"),"room password is not stored in plain text");
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr)); check(b.await(MessageType.ROOM_FAIL).get("reason").contains("비밀번호"),"secret room: joining without password rejected");
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr).put("password","wrong99")); check(b.await(MessageType.ROOM_FAIL).get("reason").contains("맞지 않"),"secret room: wrong password rejected");
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr).put("password","pass1234"));
    check(b.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==sr).getBoolean("secret"),"secret room: correct password joins");
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr).put("password","pass1234")); d.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==sr);
    e.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr).put("password","pass1234")); e.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==sr);

    // 강제퇴장 (공개방, 비밀방 모두 방장만 가능)
    b.send(Message.of(MessageType.ROOM_KICK).put("roomId",sr).put("target","Dana")); check(b.await(MessageType.ERROR, m->m.get("text").contains("방장만"))!=null,"only the owner can kick");
    a.send(Message.of(MessageType.ROOM_KICK).put("roomId",sr).put("target","Alex")); check(a.await(MessageType.ERROR, m->m.get("text").contains("자기 자신"))!=null,"owner cannot kick themselves");
    a.send(Message.of(MessageType.ROOM_KICK).put("roomId",sr).put("target","없는사람")); check(a.await(MessageType.ERROR, m->m.get("text").contains("없습니다"))!=null,"kicking someone who is not in the room is rejected");
    a.send(Message.of(MessageType.ROOM_KICK).put("roomId",sr).put("target","Dana"));
    check(d.await(MessageType.ROOM_KICKED, m->m.getInt("roomId",-1)==sr && m.get("title").equals("비밀방"))!=null,"kicked user is told");
    check(b.await(MessageType.SYSTEM, m->m.get("text").contains("Dana") && m.get("text").contains("강제퇴장"))!=null,"room is told about the kick");
    check(b.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==sr && m.getTable("members").size()==3 && m.getTable("members").stream().noneMatch(r->r[0].equals("Dana")))!=null,"kicked user removed from the member list");
    d.send(Message.of(MessageType.CHAT).put("roomId",sr).put("text","아직 있나?")); check(d.await(MessageType.ERROR, m->m.get("text").contains("입장"))!=null,"kicked user can no longer chat in that room");

    // 방장이 나가면서 다음 방장 지정
    a.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",sr).put("newOwner","없는사람")); check(a.await(MessageType.ERROR, m->m.get("text").contains("없습니다"))!=null,"designating someone not in the room is rejected");
    b.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",sr).put("newOwner","지은")); check(b.await(MessageType.ERROR, m->m.get("text").contains("방장만"))!=null,"only the owner can designate the next owner");
    a.send(Message.of(MessageType.CHAT).put("roomId",sr).put("text","아직 방에 있어"));
    check(b.await(MessageType.CHAT, m->m.get("text").equals("아직 방에 있어"))!=null,"a rejected designation does not make the owner leave");
    a.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",sr).put("newOwner","지은"));
    check(b.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==sr && m.get("owner").equals("지은"))!=null,"owner designates 지은 as the next owner");
    check(b.await(MessageType.SYSTEM, m->m.get("text").contains("지정"))!=null,"designation is announced");
    // 지정 없이 나가면 방장 다음으로 들어온 사람이 방장 (민수가 지은보다 먼저 들어왔고, Dana는 다시 들어와 가장 늦다)
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr).put("password","pass1234")); d.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==sr);
    e.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",sr));
    check(b.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==sr && m.get("owner").equals("민수"))!=null,"leaving without designating hands the room to the earliest remaining member");
    // 비밀방은 서버를 다시 켠 뒤에 확인하려고 남겨 둔다 (민수와 Dana가 들어 있음)

    // 읽음 표시
    a.send(Message.of(MessageType.ROOM_CREATE).put("title","읽음방").put("max",3)); int rr=a.await(MessageType.ROOM_JOINED).getInt("roomId",-1);
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rr)); b.await(MessageType.ROOM_JOINED);
    a.send(Message.of(MessageType.CHAT).put("roomId",rr).put("text","읽었어?"));
    Message rc=b.await(MessageType.CHAT, m->m.get("text").equals("읽었어?")); long rseq=rc.getLong("seq",0);
    check(rseq>0,"chat carries seq");
    b.send(Message.of(MessageType.CHAT_READ).put("roomId",rr).put("seq",rseq));
    Message rd=a.await(MessageType.CHAT_READ, m->m.getInt("roomId",-1)==rr && m.getTable("reads").stream().anyMatch(r->r[0].equals("민수") && Long.parseLong(r[1])>=rseq));
    check(rd!=null,"read receipt broadcast to sender");
    // 민수가 먼저 나가고 Alex가 마지막에 나간다 (둘이 동시에 나가면 처리 순서에 따라 방장이 바뀌어, 서버를 다시 켠 뒤 방장이 누구인지 정해지지 않는다)
    b.send(Message.of(MessageType.ROOM_LEAVE)); b.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==rr);
    // Alex는 읽음방에 남아 있는다: 서버를 껐다 켜도 방이 남는지 확인하려고 (마지막 사람이 나가면 방이 폭파되기 때문)
    // 마지막 사람이 나가면 방이 폭파된다
    e.send(Message.of(MessageType.ROOM_CREATE).put("title","임시방").put("max",2)); int tmpId=e.await(MessageType.ROOM_JOINED).getInt("roomId",-1);
    e.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",tmpId));
    check(e.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==tmpId)!=null,"last member leaves");
    check(d.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().noneMatch(r->r[1].equals("임시방")))!=null,"empty room is blown up when the last member leaves");
    e.send(Message.of(MessageType.ROOM_JOIN).put("roomId",tmpId)); check(e.await(MessageType.ROOM_FAIL).get("reason").contains("존재하지"),"blown-up room cannot be joined");

    // 게임 중 채팅 + 관전 (같은 채팅방 사람만)
    a.send(Message.of(MessageType.ROOM_CREATE).put("title","관전방").put("max",4)); int vr=a.await(MessageType.ROOM_JOINED, m->m.get("title").equals("관전방")).getInt("roomId",-1);
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",vr)); b.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==vr);
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",vr)); d.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==vr);
    d.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",vr).put("target","Alex")); check(d.await(MessageType.ERROR, m->m.get("text").contains("게임 중이 아닙"))!=null,"cannot spectate someone who is not playing");
    a.send(Message.of(MessageType.GAME_INVITE).put("target","민수").put("game","TIC_TAC_TOE"));
    Message vinv=b.await(MessageType.GAME_INVITE); b.send(Message.of(MessageType.GAME_INVITE_REPLY).put("inviteId",vinv.get("inviteId")).put("accept",true));
    String vs=a.await(MessageType.GAME_START, m->m.getInt("roomId",-1)==vr).get("sessionId"); b.await(MessageType.GAME_START, m->m.get("sessionId").equals(vs));
    check(d.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==vr && !m.getTable("games").isEmpty() && m.getTable("games").get(0)[1].equals("Alex"))!=null,"room members message lists the running game for the spectate button");
    a.send(Message.of(MessageType.GAME_ACTION).put("sessionId",vs).put("cell",4)); a.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(vs) && m.getInt("last",-1)==4);
    e.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",vr).put("target","Alex")); check(e.await(MessageType.ERROR, m->m.get("text").contains("입장"))!=null,"someone outside the room cannot spectate");
    b.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",vr).put("target","Alex")); check(b.await(MessageType.ERROR, m->m.get("text").contains("게임 중에는"))!=null,"a player cannot spectate");
    d.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",vr).put("target","Alex"));
    Message vst=d.await(MessageType.GAME_START, m->m.get("sessionId").equals(vs));
    check(vst.getBoolean("spectator") && vst.get("board").equals("....X....") && vst.get("turn").equals("민수"),"spectator gets the current board mid-game");
    check(a.await(MessageType.GAME_SPECTATORS, m->m.getList("spectators").contains("Dana"))!=null,"players are told who is spectating");
    b.send(Message.of(MessageType.GAME_ACTION).put("sessionId",vs).put("cell",0));
    check(d.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(vs) && m.getInt("last",-1)==0)!=null,"spectator sees moves live");
    d.send(Message.of(MessageType.GAME_ACTION).put("sessionId",vs).put("cell",8)); check(d.await(MessageType.ERROR, m->m.get("text").contains("진행 중인 게임이 아닙"))!=null,"spectator cannot play");
    a.send(Message.of(MessageType.GAME_CHAT).put("sessionId",vs).put("text","잘 부탁해"));
    check(b.await(MessageType.GAME_CHAT, m->m.get("from").equals("Alex") && m.get("text").equals("잘 부탁해"))!=null,"game chat reaches the opponent");
    check(d.await(MessageType.GAME_CHAT, m->m.get("text").equals("잘 부탁해"))!=null,"spectator can read game chat");
    d.send(Message.of(MessageType.GAME_CHAT).put("sessionId",vs).put("text","훈수")); check(d.await(MessageType.ERROR, m->m.get("text").contains("볼 수만"))!=null,"spectator cannot send game chat");
    e.send(Message.of(MessageType.GAME_CHAT).put("sessionId",vs).put("text","끼어들기")); check(e.await(MessageType.ERROR)!=null,"outsider cannot send game chat");
    d.send(Message.of(MessageType.GAME_SPECTATE_LEAVE).put("sessionId",vs));
    check(a.await(MessageType.GAME_SPECTATORS, m->m.getList("spectators").isEmpty())!=null,"stop spectating updates the list");
    d.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",vr).put("target","민수")); d.await(MessageType.GAME_START, m->m.get("sessionId").equals(vs) && m.getBoolean("spectator"));
    a.send(Message.of(MessageType.GAME_ACTION).put("sessionId",vs).put("cell",3)); a.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(vs) && m.getInt("last",-1)==3);
    b.send(Message.of(MessageType.GAME_ACTION).put("sessionId",vs).put("cell",1)); b.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(vs) && m.getInt("last",-1)==1);
    a.send(Message.of(MessageType.GAME_ACTION).put("sessionId",vs).put("cell",5));
    check(d.await(MessageType.GAME_END, m->m.get("sessionId").equals(vs))!=null,"spectator gets the game result");
    check(a.await(MessageType.GAME_END, m->m.get("sessionId").equals(vs)).getBoolean("chatOpen"),"game chat stays open when both players finish the game");
    a.send(Message.of(MessageType.GAME_CHAT).put("sessionId",vs).put("text","끝났지?"));
    check(b.await(MessageType.GAME_CHAT, m->m.get("text").equals("끝났지?"))!=null,"players can still chat after the game ends");
    check(d.await(MessageType.GAME_CHAT, m->m.get("text").equals("끝났지?"))!=null,"spectator still reads chat after the game ends");
    d.send(Message.of(MessageType.GAME_CHAT).put("sessionId",vs).put("text","훈수2")); check(d.await(MessageType.ERROR, m->m.get("text").contains("볼 수만"))!=null,"spectator still cannot send after the game ends");
    e.send(Message.of(MessageType.GAME_CHAT).put("sessionId",vs).put("text","끼어들기2")); check(e.await(MessageType.ERROR)!=null,"outsider cannot send after the game ends");
    a.send(Message.of(MessageType.GAME_CHAT).put("sessionId","nope").put("text","x")); check(a.await(MessageType.ERROR, m->m.get("text").contains("끝난"))!=null,"unknown session chat is rejected");
    // 끝난 게임의 결과 창을 닫으면 남은 사람에게 알리고, 상대가 없으면 입력을 막게 한다
    b.send(Message.of(MessageType.GAME_LEAVE).put("sessionId",vs));
    check(a.await(MessageType.GAME_CHAT, m->m.get("sessionId").equals(vs) && m.getBoolean("notice") && m.get("text").contains("민수") && !m.getBoolean("open"))!=null,"closing an ended game window tells the other player");
    check(d.await(MessageType.GAME_CHAT, m->m.get("sessionId").equals(vs) && m.getBoolean("notice"))!=null,"spectator also sees that a player closed the window");
    // 다인용(폭탄 돌리기) 도중 관전: 지금 폭탄을 가진 사람을 알려 준다
    b.send(Message.of(MessageType.LOBBY_OPEN).put("game","BOMB").put("roomId",vr)); String blid=a.await(MessageType.LOBBY_STATE, m->m.getInt("roomId",-1)==vr).get("lobbyId");
    a.send(Message.of(MessageType.LOBBY_JOIN).put("lobbyId",blid)); b.await(MessageType.LOBBY_STATE, m->m.get("lobbyId").equals(blid) && m.getList("players").size()==2);
    b.send(Message.of(MessageType.LOBBY_START).put("lobbyId",blid));
    String bs=a.await(MessageType.GAME_START, m->m.get("game").equals("BOMB")).get("sessionId");
    String holder=a.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(bs) && m.get("event").equals("HOLDER")).get("nickname");
    d.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",vr).put("target","Alex"));
    check(d.await(MessageType.GAME_START, m->m.get("sessionId").equals(bs)).get("holder").equals(holder),"bomb spectator sees who holds the bomb");
    // 관전 중에 방을 나가면 관전도 끝난다
    d.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",vr));
    check(a.await(MessageType.GAME_SPECTATORS, m->m.get("sessionId").equals(bs) && m.getList("spectators").isEmpty())!=null,"leaving the room stops spectating");
    // 기권으로 혼자 남으면 끝난 뒤 채팅 입력을 막게 한다
    a.send(Message.of(MessageType.GAME_LEAVE).put("sessionId",bs));
    Message fe=b.await(MessageType.GAME_END, m->m.get("sessionId").equals(bs)); check(fe.has("chatOpen") && !fe.getBoolean("chatOpen"),"game chat is closed when a forfeit leaves one player");
    // 3명 폭탄 돌리기에서 맨 앞 참가자가 나가면 "관전하기" 줄에서 빠진다 (나간 사람을 관전 대상으로 보내지 않게)
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",vr)); d.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==vr);
    b.send(Message.of(MessageType.LOBBY_OPEN).put("game","BOMB").put("roomId",vr)); String blid2=a.await(MessageType.LOBBY_STATE, m->m.getInt("roomId",-1)==vr && !m.get("lobbyId").equals(blid)).get("lobbyId");
    a.send(Message.of(MessageType.LOBBY_JOIN).put("lobbyId",blid2)); d.send(Message.of(MessageType.LOBBY_JOIN).put("lobbyId",blid2));
    b.await(MessageType.LOBBY_STATE, m->m.get("lobbyId").equals(blid2) && m.getList("players").size()==3);
    b.send(Message.of(MessageType.LOBBY_START).put("lobbyId",blid2));
    String bs2=a.await(MessageType.GAME_START, m->m.get("game").equals("BOMB") && !m.get("sessionId").equals(bs)).get("sessionId");
    b.send(Message.of(MessageType.GAME_LEAVE).put("sessionId",bs2));
    // 기권한 사람은 남은 사람들의 게임 채팅을 받지도, 보내지도 못한다
    a.await(MessageType.GAME_STATE, m->m.get("sessionId").equals(bs2) && m.get("event").equals("LEFT"));
    a.send(Message.of(MessageType.GAME_CHAT).put("sessionId",bs2).put("text","둘이 남았네"));
    check(d.await(MessageType.GAME_CHAT, m->m.get("text").equals("둘이 남았네"))!=null,"remaining players can still chat after someone forfeits");
    b.send(Message.of(MessageType.GAME_CHAT).put("sessionId",bs2).put("text","나도 낄래")); check(b.await(MessageType.ERROR, m->m.get("text").contains("진행 중인 게임이 아닙"))!=null,"forfeited player cannot send game chat");
    check(b.seen.stream().noneMatch(m->m.getType()==MessageType.GAME_CHAT && m.get("text").equals("둘이 남았네")),"forfeited player does not receive game chat");
    Message gm=a.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==vr && !m.getTable("games").isEmpty() && !m.getTable("games").get(0)[2].contains("민수"));
    check(!gm.getTable("games").get(0)[1].equals("민수"),"a player who quit is dropped from the spectate banner");
    // 폭탄이 터질 때까지 기다린다. 먼저 기권한 사람은 폭탄을 들고 있지 않아도 패배
    Message be=d.await(MessageType.GAME_END, m->m.get("sessionId").equals(bs2));
    check(be.getTable("results").stream().anyMatch(r->r[0].equals("민수") && r[1].equals("LOSS")) && be.getTable("results").stream().filter(r->r[1].equals("WIN")).count()==1,"player who forfeited bomb loses when it explodes");
    // 두 사람이 여러 방에 함께 있어도 대결은 신청한 방의 게임이 된다 (Alex와 민수는 관전방에 먼저 들어가 있음)
    a.send(Message.of(MessageType.ROOM_CREATE).put("title","둘째방").put("max",3)); int nr=a.await(MessageType.ROOM_JOINED, m->m.get("title").equals("둘째방")).getInt("roomId",-1);
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",nr)); b.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==nr);
    d.send(Message.of(MessageType.ROOM_JOIN).put("roomId",nr)); d.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==nr);
    a.send(Message.of(MessageType.GAME_INVITE).put("target","민수").put("game","TIC_TAC_TOE").put("roomId",nr));
    Message ninv=b.await(MessageType.GAME_INVITE); b.send(Message.of(MessageType.GAME_INVITE_REPLY).put("inviteId",ninv.get("inviteId")).put("accept",true));
    Message ns=a.await(MessageType.GAME_START, m->m.get("game").equals("TIC_TAC_TOE") && !m.get("sessionId").equals(vs)); check(ns.getInt("roomId",-1)==nr,"game belongs to the room where the invite was sent");
    d.send(Message.of(MessageType.GAME_SPECTATE).put("roomId",nr).put("target","Alex"));
    Message nsp=d.await(MessageType.GAME_START, m->m.get("sessionId").equals(ns.get("sessionId"))); check(nsp!=null && nsp.getBoolean("spectator"),"members of that room can spectate it");
    a.send(Message.of(MessageType.GAME_LEAVE).put("sessionId",ns.get("sessionId"))); b.await(MessageType.GAME_END, m->m.get("sessionId").equals(ns.get("sessionId")));
    for (C c0 : new C[]{d,b,a}) { c0.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",nr)); c0.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==nr); }
    d.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",vr)); d.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==vr);
    a.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",vr)); b.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",vr)); b.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==vr);

    // 귓속말: 채팅방과 상관없이 접속 중인 한 사람에게만
    a.send(Message.of(MessageType.WHISPER).put("target","지은").put("text","방 밖에서도 들려?"));
    Message wh=e.await(MessageType.WHISPER); check(wh.get("from").equals("Alex") && wh.get("to").equals("지은") && wh.get("text").equals("방 밖에서도 들려?"),"whisper reaches someone outside any room");
    check(a.await(MessageType.WHISPER, m->m.get("to").equals("지은"))!=null,"whisper is echoed to the sender");
    a.send(Message.of(MessageType.WHISPER).put("target","Alex").put("text","나야")); check(a.await(MessageType.ERROR, m->m.get("text").contains("자기 자신"))!=null,"cannot whisper to yourself");
    a.send(Message.of(MessageType.WHISPER).put("target","없는사람").put("text","여보세요")); check(a.await(MessageType.ERROR, m->m.get("text").contains("접속 중이 아닙"))!=null,"cannot whisper to someone offline");
    check(!Files.readString(data.resolve("chat").resolve("room"+rr+".log")).contains("방 밖에서도"),"whispers are not saved in room chat logs");
    // 입력 중 표시: 같은 방의 다른 사람에게만
    b.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rr)); b.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==rr);
    a.send(Message.of(MessageType.TYPING).put("roomId",rr).put("typing",true));
    check(b.await(MessageType.TYPING, m->m.getInt("roomId",-1)==rr && m.get("nickname").equals("Alex") && m.getBoolean("typing"))!=null,"typing is shown to others in the room");
    a.send(Message.of(MessageType.TYPING).put("roomId",rr).put("typing",false));
    check(b.await(MessageType.TYPING, m->m.getInt("roomId",-1)==rr && !m.getBoolean("typing"))!=null,"typing stop is relayed");
    a.send(Message.of(MessageType.CHAT).put("roomId",rr).put("text","입력 끝")); b.await(MessageType.CHAT, m->m.get("text").equals("입력 끝"));
    check(a.seen.stream().noneMatch(m->m.getType()==MessageType.TYPING) && e.seen.stream().noneMatch(m->m.getType()==MessageType.TYPING),"typing is not sent back to the typer or to people outside the room");
    b.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",rr)); b.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==rr);

    // 친구
    a.send(Message.of(MessageType.FRIEND_REQUEST).put("target","민수"));
    check(!a.await(MessageType.FRIEND_NOTICE).getBoolean("error"),"friend request sent");
    check(b.await(MessageType.FRIEND_REQUEST).get("from").equals("Alex"),"friend request received live");
    check(b.await(MessageType.FRIEND_LIST, m->m.getList("received").contains("Alex"))!=null,"request in receiver's list");
    a.send(Message.of(MessageType.FRIEND_REQUEST).put("target","민수")); check(a.await(MessageType.FRIEND_NOTICE, m->m.getBoolean("error")).get("text").contains("이미"),"duplicate friend request rejected");
    a.send(Message.of(MessageType.FRIEND_REQUEST).put("target","Alex")); check(a.await(MessageType.FRIEND_NOTICE, m->m.getBoolean("error")).get("text").contains("자기 자신"),"self friend rejected");
    a.send(Message.of(MessageType.FRIEND_REQUEST).put("target","없는사람")); check(a.await(MessageType.FRIEND_NOTICE, m->m.getBoolean("error")).get("text").contains("가입되지"),"unknown user rejected");
    b.send(Message.of(MessageType.FRIEND_REPLY).put("from","Alex").put("accept",true));
    check(a.await(MessageType.FRIEND_LIST, m->m.getTable("friends").stream().anyMatch(r->r[0].equals("민수")&&r[1].equals("true")))!=null,"accepted: 민수 online in Alex's list");
    check(a.await(MessageType.FRIEND_NOTICE, m->m.get("text").contains("수락"))!=null,"requester notified of accept");
    // 서로 요청하면 바로 친구
    d.send(Message.of(MessageType.FRIEND_REQUEST).put("target","Alex")); d.await(MessageType.FRIEND_NOTICE);
    a.send(Message.of(MessageType.FRIEND_REQUEST).put("target","Dana"));
    check(d.await(MessageType.FRIEND_LIST, m->m.getTable("friends").stream().anyMatch(r->r[0].equals("Alex")))!=null,"mutual requests become friends");
    // 보낸 요청 취소, 거절
    a.send(Message.of(MessageType.FRIEND_REQUEST).put("target","지은")); e.await(MessageType.FRIEND_LIST, m->m.getList("received").contains("Alex"));
    a.send(Message.of(MessageType.FRIEND_REMOVE).put("target","지은"));
    check(e.await(MessageType.FRIEND_LIST, m->m.getList("received").isEmpty())!=null,"sent request cancelled");
    e.send(Message.of(MessageType.FRIEND_REQUEST).put("target","민수")); b.await(MessageType.FRIEND_REQUEST);
    b.send(Message.of(MessageType.FRIEND_REPLY).put("from","지은").put("accept",false));
    check(e.await(MessageType.FRIEND_LIST, m->m.getList("sent").isEmpty())!=null,"declined request removed");
    String fr=Files.readString(data.resolve("friends.csv")); check(fr.contains("FRIEND,Alex,민수") && fr.contains("FRIEND,Alex,Dana"),"friends saved to file");
    // 접속 상태
    b.s.close();
    check(a.await(MessageType.FRIEND_LIST, m->m.getTable("friends").stream().anyMatch(r->r[0].equals("민수")&&r[1].equals("false")))!=null,"friend shown offline after disconnect");
    C b2=new C("B2",19090); b2.login("민수");
    check(b2.await(MessageType.FRIEND_LIST, m->m.getTable("friends").stream().anyMatch(r->r[0].equals("Alex")))!=null,"friend list sent on login");
    check(a.await(MessageType.FRIEND_LIST, m->m.getTable("friends").stream().anyMatch(r->r[0].equals("민수")&&r[1].equals("true")))!=null,"friend shown online after login");
    a.send(Message.of(MessageType.FRIEND_REMOVE).put("target","민수"));
    check(b2.await(MessageType.FRIEND_LIST, m->m.getTable("friends").isEmpty())!=null,"unfriend removes from both");
    // 서버를 다시 켜도 계정·친구 유지
    srv.stop(); Thread.sleep(300);
    PlayTalkServer srv2=new PlayTalkServer(19091,data); new Thread(()->{try{srv2.start();}catch(Exception ex){}}).start(); Thread.sleep(500);
    C a2=new C("A2",19091); a2.login("Alex");
    check(a2.await(MessageType.FRIEND_LIST, m->m.getTable("friends").stream().anyMatch(r->r[0].equals("Dana")&&r[1].equals("false")))!=null,"account and friends persist after restart");
    Message rl2=a2.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().anyMatch(r->r[1].equals("읽음방")));
    check(rl2!=null,"rooms persist after restart");
    int rr2=Integer.parseInt(rl2.getTable("rooms").stream().filter(r->r[1].equals("읽음방")).findFirst().get()[0]);
    // 서버가 꺼질 때 방에 있던 사람은 다시 로그인하면 자동으로 그 방에 돌아온다
    Message jj=a2.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==rr2);
    check(jj.getBoolean("restored"),"member is back in their room after the server restarts");
    check(jj.getInt("history",0)>=1,"chat history reloaded after restart");
    a2.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rr2)); // 이미 들어와 있으므로 아무 일도 없다
    a2.send(Message.of(MessageType.CHAT_HISTORY_REQUEST).put("roomId",rr2).put("upTo",jj.getLong("historyUpTo",0)));
    check(a2.await(MessageType.CHAT_HISTORY, m->m.getTable("messages").stream().anyMatch(r->r[1].equals("읽었어?")))!=null,"old messages readable after restart");
    // (읽음방에서는 나가지 않는다: 마지막 사람이 나가면 방이 폭파되므로 아래 폭파 테스트에 쓴다)
    // 비밀방은 서버를 다시 켜도 비밀번호가 유지된다
    Message rl3=a2.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().anyMatch(r->r[1].equals("비밀방")));
    String[] srRow=rl3.getTable("rooms").stream().filter(r->r[1].equals("비밀방")).findFirst().get();
    check(srRow[5].equals("true"),"secret flag persists after restart");
    int sr2=Integer.parseInt(srRow[0]);
    a2.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr2).put("password","wrong99")); check(a2.await(MessageType.ROOM_FAIL).get("reason").contains("맞지 않"),"secret room password still enforced after restart");
    check(srRow[2].equals("1"),"a member who has not logged in again still holds their seat");
    a2.send(Message.of(MessageType.ROOM_JOIN).put("roomId",sr2).put("password","pass1234")); check(a2.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==sr2)!=null,"correct password still works after restart");
    check(a2.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==sr2 && m.getTable("members").stream().anyMatch(r->r[0].equals("Dana") && r[1].equals("OFFLINE")))!=null,"members who have not logged in again are shown OFFLINE");
    a2.send(Message.of(MessageType.ROOM_LEAVE).put("roomId",sr2)); a2.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==sr2);
    check(a2.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().anyMatch(r->r[0].equals(String.valueOf(sr2))))!=null,"room with an offline member is not blown up when the last online person leaves");

    // 방장이 방 없애기: 다른 사람이 있으면 모두 내보내는 "방 폭파"
    C x2=new C("X2",19091); x2.join("Xavi");
    x2.send(Message.of(MessageType.ROOM_DELETE).put("roomId",rr2)); check(x2.await(MessageType.ERROR).get("text").contains("방장만"),"non-owner cannot delete or blow up a room");
    x2.send(Message.of(MessageType.ROOM_JOIN).put("roomId",rr2)); x2.await(MessageType.ROOM_JOINED);
    a2.send(Message.of(MessageType.ROOM_DELETE).put("roomId",rr2));
    check(x2.await(MessageType.ROOM_DESTROYED, m->m.getInt("roomId",-1)==rr2 && m.get("title").equals("읽음방"))!=null,"blowing up a room tells everyone inside");
    check(a2.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().noneMatch(r->r[0].equals(String.valueOf(rr2))))!=null,"owner blows up a room with others inside");
    check(!Files.readString(data.resolve("rooms.tsv")).contains("읽음방"),"blown-up room removed from file");
    x2.send(Message.of(MessageType.CHAT).put("roomId",rr2).put("text","거기 있어?")); check(x2.await(MessageType.ERROR)!=null,"nobody can keep chatting in a blown-up room");
    // 방장이 혼자 있는 방 삭제
    a2.send(Message.of(MessageType.ROOM_CREATE).put("title","임시방").put("max",2)); int tmp=a2.await(MessageType.ROOM_JOINED).getInt("roomId",-1);
    a2.send(Message.of(MessageType.ROOM_DELETE).put("roomId",tmp));
    check(a2.await(MessageType.ROOM_LEFT, m->m.getInt("roomId",-1)==tmp)!=null,"owner deleting their own room leaves it");
    check(a2.await(MessageType.ROOM_LIST, m->m.getTable("rooms").stream().noneMatch(r->r[0].equals(String.valueOf(tmp))))!=null,"owner deletes a room they are alone in");
    // 친구에게는 채팅방 없이 1:1 대결 신청
    C d2=new C("D2",19091); d2.login("Dana"); C e2=new C("E2",19091); e2.login("지은");
    check(d2.await(MessageType.ROOM_JOINED, m->m.getInt("roomId",-1)==sr2 && m.getBoolean("restored"))!=null,"secret room member is restored on login without a password");
    check(d2.await(MessageType.ROOM_MEMBERS, m->m.getInt("roomId",-1)==sr2 && m.getTable("members").stream().anyMatch(r->r[0].equals("Dana") && r[1].equals("IDLE")))!=null,"restored member is shown online again");
    a2.send(Message.of(MessageType.GAME_INVITE).put("target","지은").put("game","TIC_TAC_TOE"));
    check(a2.await(MessageType.ERROR).get("text").contains("친구"),"non-friend invite outside room rejected");
    a2.send(Message.of(MessageType.GAME_INVITE).put("target","Dana").put("game","TIC_TAC_TOE"));
    Message fi=d2.await(MessageType.GAME_INVITE); check(fi.get("from").equals("Alex"),"friend invite without room");
    d2.send(Message.of(MessageType.GAME_INVITE_REPLY).put("inviteId",fi.get("inviteId")).put("accept",true));
    Message fs=a2.await(MessageType.GAME_START); check(fs.getInt("roomId",0)==-1,"friend game starts outside room");
    a2.send(Message.of(MessageType.GAME_LEAVE).put("sessionId",fs.get("sessionId")));
    check(d2.await(MessageType.GAME_END)!=null,"friend game ends on leave");
    // 회원 탈퇴
    e2.send(Message.of(MessageType.FRIEND_REQUEST).put("target","Alex")); a2.await(MessageType.FRIEND_LIST, m->m.getList("received").contains("지은"));
    e2.send(Message.of(MessageType.ACCOUNT_DELETE).put("password","wrong1")); check(e2.await(MessageType.ACCOUNT_DELETE_FAIL).get("reason").contains("비밀번호"),"withdraw with wrong password rejected");
    e2.send(Message.of(MessageType.ROOM_CREATE).put("title","탈퇴방").put("max",2)); int wr=e2.await(MessageType.ROOM_JOINED, m->m.get("title").equals("탈퇴방")).getInt("roomId",-1);
    a2.q.clear(); a2.seen.clear(); e2.send(Message.of(MessageType.ACCOUNT_DELETE).put("password","pw지은")); check(e2.await(MessageType.ACCOUNT_DELETED)!=null,"account deleted");
    check(a2.await(MessageType.FRIEND_LIST, m->m.getList("received").isEmpty())!=null,"deleted user's friend request removed");
    a2.await(MessageType.USER_LIST, m->!m.getList("users").contains("지은")); a2.seen.clear(); a2.send(Message.of(MessageType.ROOM_JOIN).put("roomId",wr)); check(a2.await(MessageType.ROOM_FAIL).get("reason").contains("존재하지"),"deleted account does not keep a seat in rooms");
    check(!Files.readString(data.resolve("accounts.csv")).contains("지은,") && !Files.readString(data.resolve("stats.csv")).contains("지은,"),"account and stats removed from files");
    C e3=new C("E3",19091); e3.send(Message.of(MessageType.LOGIN).put("nickname","지은").put("password","pw지은")); check(e3.await(MessageType.LOGIN_FAIL).get("reason").contains("가입되지 않은"),"deleted account cannot log in");
    srv2.stop();
    System.out.println(fails==0?"ALL PASSED":("FAILURES: "+fails));
    srv.stop(); System.exit(fails==0?0:1);
  }
}
