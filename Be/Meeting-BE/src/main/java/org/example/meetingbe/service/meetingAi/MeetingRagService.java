package org.example.meetingbe.service.meetingAi;

import com.github.benmanes.caffeine.cache.*;
import org.example.meetingbe.model.Meeting;
import org.example.meetingbe.repository.MeetingNoteRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static org.example.meetingbe.service.meetingAi.MeetingQuestionPlanner.*;

@Service
public class MeetingRagService {
    private static final int NOTE_PAGE_SIZE = 200, SOURCE_BUDGET = 14000, CHUNK = 1400, LOOKUP_SOURCES = 8;
    private static final int MAX_LOOKUP_PAGES = 10;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MeetingRagService.class);
    private final MeetingNoteRepository notes;
    private final MeetingAiService ai;
    private final Clock clock;
    private final ZoneId zone;
    private record Key(Long user, Long room) {}
    public record Turn(String role, String text) {}
    public record Source(String id, Long noteId, Long meetingId, String roomCode, String meetingTitle,
                         LocalDateTime meetingStartedAt, Instant updatedAt, String excerpt) {}
    /** References and conversational draft only; never a replacement for freshly authorized sources. */
    public record Memory(String topic, String scope, String lastIntent, String lastRequest,
                         String lastDraft, List<Long> focusNoteIds, boolean continuing, List<MeetingTaskDraft.Item> taskDraft) {
        public Memory(String topic, String scope, String lastIntent, String lastRequest, String lastDraft,
                      List<Long> focusNoteIds, boolean continuing) {
            this(topic,scope,lastIntent,lastRequest,lastDraft,focusNoteIds,continuing,List.of());
        }
        static Memory empty() { return new Memory("", "", "", "", "", List.of(), false); }
    }
    public record Context(String currentDate, String currentTime, String timeZone, Long currentMeetingId,
                          String currentMeetingTitle, String intent, String scope, String periodFrom, String periodUntil,
                          List<Turn> conversation, List<Source> sources, boolean completeCoverage, Memory memory) {
        public Context(String currentDate, String currentTime, String timeZone, Long currentMeetingId,
                       String currentMeetingTitle, String intent, String scope, String periodFrom, String periodUntil,
                       List<Turn> conversation, List<Source> sources, boolean completeCoverage) {
            this(currentDate, currentTime, timeZone, currentMeetingId, currentMeetingTitle, intent, scope,
                    periodFrom, periodUntil, conversation, sources, completeCoverage, Memory.empty());
        }
    }
    public record Reply(String answer, List<Source> sources, String scope, String coverage, boolean generated) {}
    private record Session(Plan plan, List<Turn> turns, Memory memory, List<Source> sources, MeetingTaskDraft tasks, boolean broadContext) {}
    private record Ranked(MeetingNoteRepository.AiNote note, String excerpt, int score) {}
    private record Retrieval(List<Source> sources, boolean complete, boolean hasNotes, boolean fallback) {}
    private final Cache<Key, Session> sessions = Caffeine.newBuilder().maximumSize(1000)
            .expireAfterAccess(Duration.ofMinutes(30)).build();
    @org.springframework.beans.factory.annotation.Autowired
    public MeetingRagService(MeetingNoteRepository notes, MeetingAiService ai,
            @Value("${app.ai.time-zone:Asia/Ho_Chi_Minh}") String timeZone) {
        this(notes, ai, Clock.systemUTC(), ZoneId.of(timeZone));
    }
    MeetingRagService(MeetingNoteRepository notes, MeetingAiService ai, Clock clock, ZoneId zone) {
        this.notes = notes; this.ai = ai; this.clock = clock; this.zone = zone;
    }
    public Reply answer(Long userId, Meeting room, String question) {
        Key key = new Key(userId, room.getId()); Session session = sessions.getIfPresent(key);
        ZonedDateTime now = clock.instant().atZone(zone);
        Plan plan = resolve(question, session == null ? null : session.plan(), now.toLocalDate());
        boolean continuing = isFollowUp(question) && session != null && session.plan().scope() == plan.scope()
                && Objects.equals(session.plan().from(), plan.from()) && Objects.equals(session.plan().until(), plan.until())
                && session.plan().intent() != Intent.HELP && plan.intent() != Intent.HELP;
        List<Turn> conversation = continuing ? session.turns() : List.of();
        String label = label(plan);
        if (!plan.clarification().isEmpty()) return new Reply(plan.clarification(), List.of(), label, "Chưa tra cứu ghi chú", false);
        if (plan.intent() == Intent.TASK_SAVE)
            return new Reply("Bản thử hiện chỉ tạo và chỉnh bản nháp công việc trong chat, chưa hỗ trợ lưu công việc vào database. Ghi chú gốc chưa bị thay đổi.", List.of(), label, "Không ghi dữ liệu", false);
        if (plan.intent() == Intent.TASK_EDIT && (!continuing || session.tasks().items().isEmpty()))
            return new Reply("Chưa có bản nháp công việc trong phạm vi này. Hãy yêu cầu ‘Trích xuất công việc từ ghi chú cuộc họp này’ trước, rồi chỉnh bằng mã T1, T2…", List.of(), label, "Chưa chỉnh bản nháp", false);
        if (plan.intent() == Intent.CLOCK) {
            String answer = "Hôm nay là " + now.format(DateTimeFormatter.ofPattern("EEEE, dd/MM/yyyy", Locale.forLanguageTag("vi-VN")))
                    + ". Giờ hiện tại " + now.format(DateTimeFormatter.ofPattern("HH:mm")) + " (" + zone + ").";
            return new Reply(answer, List.of(), "Thời gian hệ thống", "Không dùng ghi chú để xác định ngày hiện tại", false);
        }
        boolean help = plan.intent() == Intent.HELP;
        boolean lookup = plan.intent() == Intent.LOOKUP && !(continuing && session.broadContext());
        Retrieval retrieval = help ? new Retrieval(List.of(), true, false, false) : retrieve(userId, room.getId(), plan, lookup);
        List<Source> sources = retrieval.sources();
        boolean complete = retrieval.complete();
        log.info("Meeting AI retrieval intent={} scope={} sources={} complete={} fallback={}",
                plan.intent(),plan.scope(),sources.size(),complete,retrieval.fallback());
        String coverage = help ? "Tài liệu hướng dẫn DTU MEET"
                : retrieval.fallback() ? (complete ? "Đối chiếu ghi chú cá nhân theo ngữ cảnh vì câu hỏi không trùng từ khóa"
                    : "Đang đối chiếu một phần ghi chú cá nhân theo ngữ cảnh; chưa đại diện toàn bộ lịch sử")
                : complete ? "Đã đối chiếu các ghi chú phù hợp trong phạm vi đã chọn"
                : "Phạm vi vượt giới hạn một yêu cầu; chưa đại diện toàn bộ ghi chú";
        Reply result;
        MeetingTaskDraft tasks=MeetingTaskDraft.empty();
        if (sources.isEmpty() && !help) {
            if (retrieval.hasNotes()) {
                return new Reply("Có ghi chú cá nhân trong phạm vi này nhưng chưa tìm được đoạn khớp câu hỏi. "
                        + "Hãy dùng từ khóa có trong ghi chú hoặc yêu cầu tóm tắt phạm vi đó.",
                        List.of(), label, "Chưa có đoạn ghi chú khớp câu hỏi", false);
            }
            return new Reply("Chưa có ghi chú cá nhân đã lưu có nội dung trong phạm vi này. "
                    + "Để thử trong phòng này, mở Ghi chú, nhập nội dung, bấm Lưu ghi chú rồi hỏi “Tóm tắt cuộc họp hiện tại”. "
                    + "Bạn cũng có thể hỏi “Hướng dẫn đổi mật khẩu trong DTU MEET”.",
                    List.of(), label, "Chưa có ghi chú làm nguồn", false);
        } else if (!complete && !lookup)
            result = new Reply("Phạm vi ghi chú quá lớn để tổng hợp đầy đủ trong một yêu cầu. Hãy chọn cuộc họp hoặc khoảng thời gian hẹp hơn; tôi chưa tạo bản tổng hợp toàn bộ.", List.of(), label, coverage, false);
        else {
            boolean unchanged = continuing && session.sources().equals(sources);
            if(plan.intent()==Intent.TASK_EDIT && !unchanged) {
                return new Reply("Nguồn ghi chú đã thay đổi hoặc không còn trong phạm vi này. Hãy trích xuất lại công việc trước khi chỉnh bản nháp.",List.of(),label,"Cần đối chiếu lại nguồn",false);
            }
            Context context = new Context(now.toLocalDate().toString(), now.toLocalTime().toString(), zone.toString(), room.getId(),
                    Objects.toString(room.getTitle(), ""), plan.intent().name(), label,
                    plan.from() == null ? "" : plan.from().toString(), plan.until() == null ? "" : plan.until().toString(),
                    unchanged ? conversation : List.of(), sources, complete,
                    refreshedMemory(continuing ? session.memory() : Memory.empty(), sources, continuing, unchanged));
            if (!unchanged) conversation = List.of();
            if(plan.intent()==Intent.TASKS || plan.intent()==Intent.TASK_EDIT) {
                tasks=ai.draftTasks(question,context,plan.intent()==Intent.TASK_EDIT ? session.tasks() : MeetingTaskDraft.empty());
                result=new Reply(tasks.render(),sources,label,coverage,true);
            } else {
                result = new Reply(ai.answerRag(question, context), sources, label, coverage, true);
                if(unchanged) tasks=session.tasks();
            }
        }
        List<Turn> turns = new ArrayList<>(conversation);
        turns.add(new Turn("user", shorten(question))); turns.add(new Turn("assistant", shorten(result.answer())));
        // Failed/no-evidence requests must not replace the last useful work context.
        if (result.generated() && !help) {
            String topic = continuing ? session.memory().topic() : shorten(question, 2000);
            Memory memory = new Memory(topic, label, plan.intent().name(), shorten(question, 2000),
                    shorten(result.answer(), 4500), sources.stream().map(Source::noteId).distinct().toList(), true,tasks.items());
            sessions.put(key, new Session(plan, List.copyOf(turns.subList(Math.max(0, turns.size() - 8), turns.size())), memory, sources, tasks,
                    !lookup || retrieval.fallback()));
        }
        return result;
    }
    private Retrieval retrieve(Long userId, Long roomId, Plan plan, boolean lookup) {
        Long roomFilter = plan.scope() == Scope.CURRENT ? roomId : null;
        Long exclude = plan.scope() == Scope.PREVIOUS ? roomId : null;
        if (exclude != null) {
            var latest = notes.findAiNotes(userId, null, exclude, null, null, PageRequest.of(0, 1));
            if (latest.isEmpty()) return new Retrieval(List.of(), true, false, false);
            roomFilter = latest.get(0).getMeetingId();
        }
        LocalDateTime from = plan.from() == null ? null : plan.from().atStartOfDay();
        LocalDateTime until = plan.until() == null ? null : plan.until().atStartOfDay();
        int sourceLimit = lookup ? LOOKUP_SOURCES : 24;
        int pageSize = lookup ? NOTE_PAGE_SIZE : NOTE_PAGE_SIZE + 1;
        Set<String> searchTerms = lookup ? terms(plan.search()) : Set.of();
        boolean allowRoomNotes = plan.scope() == Scope.CURRENT && !searchTerms.isEmpty();
        List<Ranked> chunks = new ArrayList<>();
        List<Ranked> fallbackCandidates = new ArrayList<>();
        boolean complete = true;
        boolean hasNotes = false;
        for (int page = 0; ; page++) {
            var candidates = notes.findAiNotes(userId, roomFilter, exclude, from, until, PageRequest.of(page, pageSize));
            int count = Math.min(candidates.size(), NOTE_PAGE_SIZE);
            for (var note : candidates.subList(0, count)) {
                if (collectChunks(note, searchTerms, allowRoomNotes, chunks)) hasNotes = true;
                if (lookup && fallbackCandidates.size() < 25) {
                    collectChunks(note, Set.of(), false, fallbackCandidates);
                    if (fallbackCandidates.size()>25) fallbackCandidates.subList(25,fallbackCandidates.size()).clear();
                }
            }
            if (!lookup) {
                complete = candidates.size() <= NOTE_PAGE_SIZE;
                break;
            }
            chunks.sort(Comparator.comparingInt(Ranked::score).reversed());
            // Keep one extra match to detect incomplete source coverage.
            if (chunks.size() > sourceLimit + 1) chunks.subList(sourceLimit + 1, chunks.size()).clear();
            if (candidates.size() < pageSize) break;
            if (page + 1 >= MAX_LOOKUP_PAGES) { complete = false; break; }
        }
        if (allowRoomNotes && chunks.stream().anyMatch(chunk -> chunk.score() > 0)) chunks.removeIf(chunk -> chunk.score() == 0);
        boolean fallback = lookup && (chunks.isEmpty() || chunks.get(0).score() == 0) && !fallbackCandidates.isEmpty();
        if (fallback) { chunks=fallbackCandidates; sourceLimit=24; }
        List<Source> sources = new ArrayList<>();
        int used = 0;
        for (var chunk : chunks) {
            if (sources.size() >= sourceLimit || used + chunk.excerpt().length() > SOURCE_BUDGET) {
                complete = false;
                break;
            }
            var note = chunk.note();
            used += chunk.excerpt().length();
            sources.add(new Source("N" + (sources.size() + 1), note.getNoteId(), note.getMeetingId(), note.getRoomCode(),
                    Objects.toString(note.getMeetingTitle(), ""), note.getMeetingStartedAt(), note.getUpdatedAt(), chunk.excerpt()));
        }
        return new Retrieval(List.copyOf(sources), complete, hasNotes, fallback);
    }
    private static boolean collectChunks(MeetingNoteRepository.AiNote note, Set<String> searchTerms,
                                         boolean allowRoomNotes, List<Ranked> chunks) {
        String content = Objects.toString(note.getContent(), "");
        if (content.isBlank()) return false;
        // All excerpts in the current room share its title, so only score the note content there.
        String title = allowRoomNotes ? "" : Objects.toString(note.getMeetingTitle(), "");
        for (int start = 0; start < content.length(); start += CHUNK) {
            int end = Math.min(content.length(), start + CHUNK);
            String excerpt = content.substring(start, end);
            if (excerpt.isBlank()) continue;
            int score = 0;
            if (!searchTerms.isEmpty()) {
                Set<String> found = terms(excerpt + " " + title);
                found.retainAll(searchTerms);
                if (found.isEmpty() && !allowRoomNotes) continue;
                score = found.size();
            }
            chunks.add(new Ranked(note, excerpt, score));
        }
        return true;
    }
    private static Memory refreshedMemory(Memory previous, List<Source> sources, boolean continuing, boolean unchanged) {
        Set<Long> available = new HashSet<>(); sources.forEach(source -> available.add(source.noteId()));
        return new Memory(previous.topic(), previous.scope(), previous.lastIntent(), previous.lastRequest(),
                unchanged ? previous.lastDraft() : "", previous.focusNoteIds().stream().filter(available::contains).toList(), continuing,
                unchanged ? previous.taskDraft() : List.of());
    }
    private static String shorten(String text) { return shorten(text, 1500); }
    private static String shorten(String text, int limit) { return text.substring(0, Math.min(text.length(), limit)); }
    private static Set<String> terms(String text) {
        Set<String> result = new HashSet<>(Arrays.asList(normalize(text).split("[^\\p{L}\\p{N}]+")));
        result.removeAll(Set.of("", "toi", "ban", "cua", "trong", "cuoc", "hop", "ghi", "chu", "noi", "dung", "ngay", "hom", "nay", "la", "gi", "nao", "khi", "co", "va", "cho", "biet", "hay", "ve", "the", "do", "cau", "hoi"));
        result.removeIf(term -> term.length() < 2); return result;
    }
}
