package com.learninge.server.content.edit;

import com.learninge.server.content.domain.ContentBundle.Question;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * CSV câu hỏi trắc nghiệm: {@code question,option_a,option_b,option_c,option_d,correct,explanation}. {@code correct}
 * là A–D (nhận cả 1–4). Dòng tiêu đề không bắt buộc; thêm được cột {@code passage} (đoạn văn).
 */
public final class QuestionCsv {
    public static final List<String> COLUMNS =
            List.of("question", "option_a", "option_b", "option_c", "option_d", "correct", "explanation");
    static final String PASSAGE = "passage";
    private static final String QUESTION = "question";
    private static final String CORRECT = "correct";
    static final String EXPLANATION = "explanation";
    private static final List<String> OPTIONS = COLUMNS.subList(1, 5);
    private static final String LETTERS = "ABCD";
    private static final Map<String, String> NAMES = names();

    private QuestionCsv() {
    }

    /**
     * Một dòng đọc được; {@code columns} là các trường dòng này có.
     */
    record Line(int line, Question question, Set<String> columns) {
    }

    record Parsed(List<Line> lines, List<CsvImport.RowError> errors, List<String> notes) {
    }

    /**
     * Có BOM để Excel nhận ra UTF-8; cột {@code passage} chỉ có khi đề có đoạn văn.
     */
    public static String format(List<Question> questions) {
        boolean passages = questions.stream().anyMatch(q -> q.passage() != null);
        List<String> header = new ArrayList<>(COLUMNS);
        if (passages) {
            header.add(PASSAGE);
        }
        StringBuilder csv = new StringBuilder(CsvText.BOM).append(CsvText.line(header));
        for (Question q : questions) {
            List<String> options = q.options() == null ? List.of() : q.options();
            List<String> cells = new ArrayList<>();
            cells.add(q.question());
            for (int i = 0; i < 4; i++) {
                cells.add(i < options.size() ? options.get(i) : null);
            }
            cells.add(q.correctIndex() >= 0 && q.correctIndex() < 4 ? LETTERS.substring(q.correctIndex(),
                    q.correctIndex() + 1) : String.valueOf(q.correctIndex()));
            cells.add(q.explanation());
            if (passages) {
                cells.add(q.passage());
            }
            csv.append(CsvText.line(cells));
        }
        return csv.toString();
    }

    static Parsed parse(String text) {
        CsvText.Table table = CsvText.read(text);
        List<CsvText.Row> rows = table.rows();
        List<String> notes = new ArrayList<>();
        if (table.note() != null) {
            notes.add(table.note());
        }
        List<String> header = header(rows.getFirst(), notes);
        List<CsvText.Row> data = header == null ? rows : rows.subList(1, rows.size());
        List<Line> lines = new ArrayList<>();
        List<CsvImport.RowError> errors = new ArrayList<>();
        for (CsvText.Row row : data) {
            if (header == null && row.cells().size() < 6) {
                errors.add(new CsvImport.RowError(row.line(), "cần 6 hoặc 7 cột: câu hỏi, 4 lựa chọn A–D, đáp án đúng"
                        + " và giải thích (không bắt buộc); dòng này có " + row.cells().size() + " cột"));
                continue;
            }
            List<String> names = header != null ? header : COLUMNS;
            if (row.cells().subList(Math.min(names.size(), row.cells().size()), row.cells().size()).stream()
                    .anyMatch(c -> !c.isBlank())) {
                errors.add(new CsvImport.RowError(row.line(),
                        "nhiều ô hơn " + (header != null ? "dòng tiêu đề" : "7 cột")
                                + "; kiểm tra dấu ngăn cách và dấu nháy"));
                continue;
            }
            Map<String, String> cells = new HashMap<>();
            for (int i = 0; i < names.size(); i++) {
                if (names.get(i) != null) {
                    cells.putIfAbsent(names.get(i), row.cell(i));
                }
            }
            String error = check(cells);
            if (error != null) {
                errors.add(new CsvImport.RowError(row.line(), error));
                continue;
            }
            List<String> options = OPTIONS.stream().map(cells::get).toList();
            Question question = new Question(0, blankToNull(cells.get(PASSAGE)), cells.get(QUESTION), options,
                    correct(cells.get(CORRECT)), blankToNull(cells.get(EXPLANATION)), null, null);
            lines.add(new Line(row.line(), question, Set.copyOf(cells.keySet())));
        }
        return new Parsed(lines, errors, notes);
    }

    private static String check(Map<String, String> cells) {
        if (cells.getOrDefault(QUESTION, "").isEmpty()) {
            return "thiếu câu hỏi (cột question)";
        }
        for (int i = 0; i < 4; i++) {
            if (cells.getOrDefault(OPTIONS.get(i), "").isEmpty()) {
                return "thiếu lựa chọn " + LETTERS.charAt(i) + " (cột " + OPTIONS.get(i) + ")";
            }
        }
        if (new HashSet<>(OPTIONS.stream().map(cells::get).toList()).size() < 4) {
            return "4 lựa chọn phải khác nhau";
        }
        String correct = cells.getOrDefault(CORRECT, "");
        if (correct(correct) < 0) {
            return correct.isEmpty() ? "thiếu đáp án đúng (cột correct: A, B, C hoặc D)"
                    : "đáp án đúng phải là A, B, C hoặc D (hoặc 1–4), đang là \"" + correct + "\"";
        }
        return null;
    }

    /**
     * Vị trí 0–3 của đáp án {@code A}–{@code D} hoặc {@code 1}–{@code 4}; -1 nếu sai.
     */
    static int correct(String value) {
        String v = value.strip().toUpperCase(Locale.ROOT);
        if (v.length() != 1) {
            return -1;
        }
        int letter = LETTERS.indexOf(v.charAt(0));
        return letter >= 0 ? letter : "1234".indexOf(v.charAt(0));
    }

    /**
     * Tên trường của từng cột nếu dòng đầu là tiêu đề (cùng luật với bộ từ, xem {@link WordCsv#looksLikeHeader});
     * {@code null} nếu là dữ liệu. Tên một chữ như "a", "b" có thể là lựa chọn nên không tính.
     */
    private static List<String> header(CsvText.Row first, List<String> notes) {
        List<String> names = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (String cell : first.cells()) {
            String name = CsvText.columnName(cell);
            String field = NAMES.get(name);
            names.add(field);
            if (field == null && !name.isEmpty()) {
                unknown.add(cell.strip());
            }
        }
        if (!WordCsv.looksLikeHeader(first, NAMES)) {
            return null;
        }
        if (!unknown.isEmpty()) {
            notes.add("Bỏ qua cột lạ: " + String.join(", ", unknown));
        }
        return names;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static Map<String, String> names() {
        Map<String, String> names = new HashMap<>();
        put(names, QUESTION, "question", "câu_hỏi", "cau_hoi");
        for (int i = 0; i < 4; i++) {
            String letter = String.valueOf(LETTERS.charAt(i)).toLowerCase(Locale.ROOT);
            put(names, OPTIONS.get(i), OPTIONS.get(i), letter, "option" + letter, "lựa_chọn_" + letter,
                    "lua_chon_" + letter, "đáp_án_" + letter, "dap_an_" + letter);
        }
        put(names, CORRECT, "correct", "answer", "correct_answer", "đáp_án", "dap_an", "đáp_án_đúng", "dap_an_dung");
        put(names, EXPLANATION, "explanation", "giải_thích", "giai_thich");
        put(names, PASSAGE, "passage", "đoạn_văn", "doan_van");
        return names;
    }

    private static void put(Map<String, String> names, String field, String... aliases) {
        Arrays.stream(aliases).forEach(alias -> names.put(alias, field));
    }
}
