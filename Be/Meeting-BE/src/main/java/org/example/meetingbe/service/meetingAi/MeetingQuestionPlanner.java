package org.example.meetingbe.service.meetingAi;

import java.text.Normalizer;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.*;

/** Cheap deterministic routing before any note retrieval or model call. */
public final class MeetingQuestionPlanner {
    private static final Pattern CURRENT_ROOM = Pattern.compile(
            "\\b(?:cuoc hop hien tai|phong hien tai|cuoc hop hien gio|phong nay|cuoc hop nay|dang hop)\\b");

    public enum Intent { CLOCK, HELP, LOOKUP, SUMMARY, ANALYSIS, PLAN, TASKS, TASK_EDIT, TASK_SAVE }
    public enum Scope { CURRENT, TODAY, YESTERDAY, THIS_WEEK, LAST_WEEK, HISTORY, PREVIOUS, DATE }
    public record Plan(Intent intent, Scope scope, LocalDate from, LocalDate until, String search, String clarification) {}
    public static String normalize(String text) {
        return Normalizer.normalize(Objects.toString(text, "").toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ").trim();
    }
    private static boolean has(String text, String... phrases) {
        return Arrays.stream(phrases).anyMatch(text::contains);
    }
    public static boolean isFollowUp(String question) {
        String text = normalize(question);
        return has(text, "viec do", "nhung viec tren", "cac viec tren", "nhung viec do", "cac viec do",
                "danh sach tren", "ke hoach do", "noi dung do", "nguoi do", "them chi tiet", "chi tiet hon",
                "kiem tra lai", "cau hoi toi", "tiep tuc", "viec nao", "viec nay")
                || isTaskEdit(text) || isTaskSave(text)
                || text.matches("^(vay|con)(\\s.*)?")
                || text.matches("^(lap ke hoach|de xuat ke hoach)( cho)?( tuan toi)?[?.!]*$");
    }
    private static boolean isTaskEdit(String text) {
        return has(text, "doi deadline", "sua deadline", "doi han", "sua han", "doi nguoi phu trach", "doi trang thai",
                "sua cong viec", "sua viec", "cap nhat viec", "danh dau viec", "chuyen viec", "gan viec");
    }
    private static boolean isTaskSave(String text) {
        return has(text, "xac nhan luu", "luu danh sach", "luu cong viec", "luu ke hoach");
    }
    public static Plan resolve(String question, Plan previous, LocalDate today) {
        String text = normalize(question);
        boolean personalNotes = has(text, "theo ghi chu", "trong ghi chu", "noi dung ghi chu", "lich su ghi chu",
                "tat ca ghi chu", "cac ghi chu", "ghi chu cua toi", "ghi chu cua minh", "toi da ghi", "minh da ghi",
                "tu ghi chu", "ghi chu da", "ghi chu truoc", "da train", "da nap cho ai");
        boolean listNotes = has(text, "liet ke", "danh sach", "tat ca ghi chu") && personalNotes;
        Intent intent = has(text, "hom nay ngay may", "hom nay la ngay may", "ngay hom nay la ngay may", "ngay hom nay ngay may", "hom nay la ngay bao nhieu", "hom nay la thu may", "hom nay thu may", "bay gio la may gio", "bay gio may gio") ? Intent.CLOCK
                : isProductHelp(text, personalNotes) ? Intent.HELP
                : isTaskSave(text) ? Intent.TASK_SAVE
                : isTaskEdit(text) ? Intent.TASK_EDIT
                : has(text, "trich xuat", "liet ke cong viec", "liet ke cac cong viec", "tach cong viec", "rut ra cong viec", "danh sach cong viec", "viec chua xong", "viec chua hoan thanh") ? Intent.TASKS
                : has(text, "lap ke hoach", "de xuat", "goi y ke hoach", "nen lam gi", "uu tien") ? Intent.PLAN
                : has(text, "phan tich", "so sanh", "mau thuan", "rui ro", "danh gia") ? Intent.ANALYSIS
                : listNotes || has(text, "tom tat", "tong hop", "noi dung", "da ban", "nhung viec", "cong viec con lai",
                        "su kien gi", "su kien nao", "co gi dien ra", "dien ra nhung gi", "da lam gi",
                        "hop gi", "hop ve gi", "thao luan gi", "da ghi gi", "ghi chu gi") ? Intent.SUMMARY
                : Intent.LOOKUP;
        if (intent == Intent.HELP) return new Plan(intent, Scope.CURRENT, null, null, question, "");
        // Dates in a draft edit are values to change, not a new retrieval period.
        if(intent==Intent.TASK_EDIT || intent==Intent.TASK_SAVE) {
            return previous==null ? new Plan(intent,Scope.CURRENT,null,null,question,"")
                    : new Plan(intent,previous.scope(),previous.from(),previous.until(),previous.search(),"");
        }
        Matcher currentRoom = CURRENT_ROOM.matcher(text);
        boolean explicitCurrent = currentRoom.find();
        Scope scope = explicitCurrent ? Scope.CURRENT
                : has(text, "hom qua") ? Scope.YESTERDAY
                : has(text, "tuan truoc") ? Scope.LAST_WEEK
                : has(text, "tuan nay") ? Scope.THIS_WEEK
                : has(text, "hom nay") ? Scope.TODAY
                : has(text, "lich su", "tat ca", "cac cuoc hop", "nhung cuoc hop", "cuoc hop khac", "truoc day") ? Scope.HISTORY
                : has(text, "cuoc hop truoc", "cuoc hop gan nhat") ? Scope.PREVIOUS : null;
        boolean explicit = scope != null;
        if (scope == null) scope = intent == Intent.LOOKUP || personalNotes ? Scope.HISTORY : Scope.CURRENT;
        LocalDate from = null, until = null;
        Matcher range = Pattern.compile("tu\\s+(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})\\s+den\\s+(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})").matcher(text);
        if (!explicitCurrent && range.find()) {
            try {
                from = LocalDate.of(Integer.parseInt(range.group(3)), Integer.parseInt(range.group(2)), Integer.parseInt(range.group(1)));
                until = LocalDate.of(Integer.parseInt(range.group(6)), Integer.parseInt(range.group(5)), Integer.parseInt(range.group(4))).plusDays(1);
                if (!until.isAfter(from)) throw new DateTimeException("Reversed range");
            } catch (DateTimeException error) { return new Plan(intent, scope, null, null, question, "Khoảng ngày không hợp lệ. Hãy ghi từ dd/MM/yyyy đến dd/MM/yyyy."); }
            scope = Scope.DATE; explicit = true;
        }
        Matcher date = Pattern.compile("(?:cuoc hop|ghi chu|noi dung).*?ngay\\s+(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})").matcher(text);
        if (!explicitCurrent && scope != Scope.DATE && date.find()) {
            try { from = LocalDate.of(Integer.parseInt(date.group(3)), Integer.parseInt(date.group(2)), Integer.parseInt(date.group(1))); }
            catch (DateTimeException error) { return new Plan(intent, scope, null, null, question, "Ngày bạn yêu cầu không hợp lệ. Hãy ghi ngày theo dd/MM/yyyy."); }
            scope = Scope.DATE; until = from.plusDays(1); explicit = true;
        }
        boolean followUp = isFollowUp(question);
        boolean scopeOnly = text.replaceAll("\\b(vay|con|trong|cuoc|hop|hien|gio|tai|nay|thi|sao|o|the)\\b", " ")
                .replaceAll("[^\\p{L}\\p{N}]", "").isBlank();
        String search = intent == Intent.LOOKUP && explicitCurrent ? currentRoom.replaceAll(" ") : question;
        if (explicitCurrent && followUp && scopeOnly && previous != null && intent == Intent.LOOKUP) {
            intent = previous.intent() == Intent.HELP ? Intent.SUMMARY : previous.intent();
            search = previous.intent() == Intent.LOOKUP ? previous.search() : question;
        }
        if (!explicit && followUp && previous != null) {
            scope = previous.scope(); from = previous.from(); until = previous.until();
            search = previous.search();
            if (intent == Intent.LOOKUP && (scopeOnly || has(text, "them chi tiet", "chi tiet hon", "cau hoi toi", "kiem tra lai"))) intent = previous.intent();
        }
        if (has(text, "thang nay", "thang truoc") && !explicitCurrent)
            return new Plan(intent, scope, null, null, search, "Bạn muốn tổng hợp khoảng ngày nào? Hãy nêu phạm vi cụ thể hoặc hỏi theo tuần/cuộc họp hiện tại.");
        switch (scope) {
            case TODAY -> { from = today; until = today.plusDays(1); }
            case YESTERDAY -> { from = today.minusDays(1); until = today; }
            case THIS_WEEK -> { from = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); until = from.plusWeeks(1); }
            case LAST_WEEK -> { until = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); from = until.minusWeeks(1); }
        }
        return new Plan(intent, scope, from, until, search, "");
    }
    private static boolean isProductHelp(String text, boolean personalNotes) {
        if (personalNotes) return false;
        String words = " " + text.replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
        boolean instruction = has(words, " cach ", " lam sao ", " lam the nao ", " huong dan ", " the nao ",
                " o dau ", " bam dau ", " o muc nao ", " la gi ", " dung de lam gi ",
                " lam duoc gi ", " ho tro gi ", " quyen loi gi ", " gioi han ", " toi da ");
        boolean application = has(words, " dtu meet ", " dtumeet ", " ung dung nay ");
        if (application && (instruction || has(words, " tinh nang ", " chuc nang ", " gioi thieu ", " lam gi "))) return true;

        boolean feature = has(words, " dang ky ", " dang nhap ", " mat khau ", " otp ",
                " ho so ", " tao phong ", " tao cuoc hop ", " tham gia ", " len lich ", " len ke hoach truoc ",
                " lich su cuoc hop ", " lich su hop ", " mic ", " micro ", " camera ", " chia se man hinh ",
                " ghi hinh ", " ghi am ", " ban ghi ", " tro chuyen ", " chat ", " tro ly ai ", " tom tat ai ",
                " tom tat bang ai ", " chep loi ", " diem thuong ", " tich diem ", " doi qua ", " vip ", " thanh toan ",
                " phong cho ", " co host ", " chuyen host ", " khoa phong ", " mat ma ", " lien he ", " quan tri ",
                " quan ly nguoi dung ", " thong ke ", " luu ghi chu ", " tao ghi chu ", " mo ghi chu ", " them ghi chu ", " tai ghi chu ");
        boolean capability = (application || words.startsWith(" co ")) && words.endsWith(" khong ");
        return feature && (instruction || capability);
    }
    public static String label(Plan plan) {
        if (plan.intent() == Intent.HELP) return "Hướng dẫn DTU MEET";
        return switch (plan.scope()) {
            case CURRENT -> "Cuộc họp hiện tại";
            case HISTORY -> "Lịch sử ghi chú cá nhân";
            case PREVIOUS -> "Cuộc họp trước gần nhất có ghi chú";
            default -> "Cuộc họp từ " + plan.from() + " đến trước " + plan.until();
        };
    }
    private MeetingQuestionPlanner() {}
}
