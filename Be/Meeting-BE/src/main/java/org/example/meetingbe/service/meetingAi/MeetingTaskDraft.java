package org.example.meetingbe.service.meetingAi;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.*;
import static org.example.meetingbe.service.meetingAi.MeetingQuestionPlanner.normalize;

/** Trial work items: session-only, no database writes or account assignments. */
public record MeetingTaskDraft(List<Item> items) {
    public record Evidence(String sourceId, String quote) {}
    public record Item(String id, String title, String assignee, String dueDate, String status,
                       List<Evidence> evidence, List<String> userAdjustedFields) {}
    public static MeetingTaskDraft empty() { return new MeetingTaskDraft(List.of()); }
    private static final Set<String> FIELDS = Set.of("assignee", "dueDate", "status");
    private static final Set<String> STATUSES = Set.of("UNKNOWN", "TODO", "IN_PROGRESS", "DONE", "BLOCKED");

    public static Map<String,Object> schema() {
        var string = Map.of("type", "STRING");
        var evidence = Map.of("type", "OBJECT", "properties", Map.of("sourceId",string,"quote",string),
                "required",List.of("sourceId","quote"));
        var properties = new LinkedHashMap<String,Object>();
        for (String name : List.of("id","title","assignee","dueDate")) properties.put(name,string);
        properties.put("status",Map.of("type","STRING","enum",STATUSES.stream().sorted().toList()));
        properties.put("evidence",Map.of("type","ARRAY","items",evidence));
        properties.put("userAdjustedFields",Map.of("type","ARRAY","items",Map.of("type","STRING","enum",FIELDS.stream().sorted().toList())));
        return Map.of("type","OBJECT","properties",Map.of("tasks",Map.of("type","ARRAY","items",
                Map.of("type","OBJECT","properties",properties,"required",List.copyOf(properties.keySet())))),"required",List.of("tasks"));
    }

    public static MeetingTaskDraft parse(JsonNode root, List<MeetingRagService.Source> sources,
                                          MeetingTaskDraft previous, String question) throws IOException {
        JsonNode tasks=root == null ? null : root.get("tasks");
        if(tasks == null || !tasks.isArray() || tasks.size()>20) throw new IOException("Invalid task list");
        Map<String,String> excerpts=new HashMap<>(); sources.forEach(s->excerpts.put(s.id(),s.excerpt()));
        Map<String,Item> old=new HashMap<>(); previous.items().forEach(t->old.put(t.id(),t));
        Set<String> targets=new HashSet<>();
        var codes=java.util.regex.Pattern.compile("\\bT[1-9][0-9]?\\b",java.util.regex.Pattern.CASE_INSENSITIVE).matcher(question);
        while(codes.find()) targets.add(codes.group().toUpperCase(Locale.ROOT));
        List<Item> result=new ArrayList<>(); Set<String> ids=new HashSet<>(); int quoteBudget=0;
        if(!old.isEmpty() && tasks.size()!=old.size()) throw new IOException("Edit changed task set");
        for(JsonNode task:tasks) {
            String id=text(task,"id",10), title=text(task,"title",300), assignee=text(task,"assignee",150),
                    dueDate=text(task,"dueDate",150), status=text(task,"status",30);
            if(!id.matches("T[1-9][0-9]?") || !ids.add(id) || title.isBlank() || !STATUSES.contains(status)) throw new IOException("Invalid task");
            if(!task.path("evidence").isArray() || task.path("evidence").isEmpty() || task.path("evidence").size()>5) throw new IOException("Missing evidence");
            List<Evidence> evidence=new ArrayList<>(); StringBuilder facts=new StringBuilder();
            for(JsonNode entry:task.path("evidence")) {
                String sourceId=text(entry,"sourceId",10), quote=text(entry,"quote",600);
                quoteBudget+=quote.length(); if(quoteBudget>10000) throw new IOException("Evidence exceeds budget");
                if(quote.isBlank() || !excerpts.containsKey(sourceId) || !normalize(excerpts.get(sourceId)).contains(normalize(quote))) throw new IOException("Unsupported evidence");
                evidence.add(new Evidence(sourceId,quote)); facts.append(' ').append(quote);
            }
            if(!task.path("userAdjustedFields").isArray()) throw new IOException("Invalid adjustments");
            List<String> adjusted=new ArrayList<>();
            for(JsonNode field:task.path("userAdjustedFields")) {
                if(!field.isTextual() || !FIELDS.contains(field.asText()) || adjusted.contains(field.asText())) throw new IOException("Invalid adjustment field");
                adjusted.add(field.asText());
            }
            Item prior=old.get(id);
            if(!old.isEmpty() && (prior==null || !prior.title().equals(title))) throw new IOException("Edit changed task identity");
            if(!adjusted.isEmpty() && (prior==null || !prior.title().equals(title))) throw new IOException("Unknown adjusted task");
            if(prior!=null && !adjusted.containsAll(prior.userAdjustedFields())) throw new IOException("Lost user adjustment provenance");
            for(String field:FIELDS) {
                String value=switch(field) { case "assignee"->assignee; case "dueDate"->dueDate; default->status; };
                if(prior!=null) {
                    String oldValue=switch(field) { case "assignee"->prior.assignee(); case "dueDate"->prior.dueDate(); default->prior.status(); };
                    if(!value.equals(oldValue) && (!adjusted.contains(field) || !targets.isEmpty() && !targets.contains(id)))
                        throw new IOException("Changed an unrequested task or field");
                }
                if(adjusted.contains(field)) {
                    String priorValue=switch(field) { case "assignee"->prior.assignee(); case "dueDate"->prior.dueDate(); default->prior.status(); };
                    boolean already=prior.userAdjustedFields().contains(field) && priorValue.equals(value);
                    if(!already && !(field.equals("status") ? supportsStatus(question,value) : !value.isBlank() && normalize(question).contains(normalize(value)))) throw new IOException("Adjustment not requested");
                } else if(field.equals("status")) {
                    if(!supportsStatus(facts.toString(),value)) throw new IOException("Unsupported status");
                } else if(!value.isBlank() && !normalize(facts.toString()).contains(normalize(value))) throw new IOException("Unsupported task field");
            }
            result.add(new Item(id,title,assignee,dueDate,status,List.copyOf(evidence),List.copyOf(adjusted)));
        }
        return new MeetingTaskDraft(List.copyOf(result));
    }
    private static String text(JsonNode node,String field,int limit) throws IOException {
        JsonNode value=node.get(field);
        if(value==null || !value.isTextual() || value.asText().length()>limit) throw new IOException("Invalid field");
        return value.asText().trim();
    }
    private static boolean supportsStatus(String facts,String status) {
        String value=normalize(facts);
        return switch(status) {
            case "UNKNOWN"->true;
            case "TODO"->value.contains("chua bat dau") || value.contains("can lam") || value.contains("chua lam");
            case "IN_PROGRESS"->value.contains("dang lam") || value.contains("dang thuc hien") || value.contains("dang viet") || value.contains("dang kiem thu");
            case "DONE"->!value.contains("chua") && !value.contains("khong") && (value.contains("hoan thanh") || value.contains("da xong"));
            case "BLOCKED"->value.contains("bi chan") || value.contains("dang cho") || value.contains("chua the tiep tuc");
            default->false;
        };
    }
    public String render() {
        if(items.isEmpty()) return "Chưa tìm thấy công việc rõ ràng trong ghi chú thuộc phạm vi đã chọn. Không tạo thêm công việc dựa trên suy đoán.";
        StringBuilder out=new StringBuilder("Bản nháp công việc từ ghi chú cá nhân (chưa lưu):\n");
        for(Item item:items) {
            out.append('\n').append(item.id()).append(". ").append(item.title()).append('\n');
            out.append("Người phụ trách: ").append(display(item.assignee())).append(mark(item,"assignee")).append('\n');
            out.append("Hạn hoàn thành: ").append(display(item.dueDate())).append(mark(item,"dueDate")).append('\n');
            String status=switch(item.status()) {case "TODO"->"Chưa bắt đầu";case "IN_PROGRESS"->"Đang thực hiện";case "DONE"->"Đã hoàn thành";case "BLOCKED"->"Đang bị chặn";default->"Chưa xác định";};
            out.append("Trạng thái: ").append(status).append(mark(item,"status")).append('\n');
            out.append("Nguồn ghi chú: "); item.evidence().stream().map(Evidence::sourceId).distinct().forEach(id->out.append('[').append(id).append("] "));
            out.append('\n');
        }
        return out.append("\nBạn có thể yêu cầu chỉnh bản nháp bằng mã T1, T2… hoặc hỏi ưu tiên/kế hoạch. Bản thử chưa lưu công việc và chưa cập nhật ghi chú gốc.").toString();
    }
    private static String display(String text) {return text.isBlank()?"Chưa xác định":text;}
    private static String mark(Item item,String field) {return item.userAdjustedFields().contains(field)?" (bạn chỉnh trong bản nháp)":"";}
}
