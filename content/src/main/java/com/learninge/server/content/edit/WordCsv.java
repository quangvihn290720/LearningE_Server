package com.learninge.server.content.edit;

import com.learninge.server.content.domain.ContentBundle.Word;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * CSV từ vựng cùng mẫu với app: {@code term,reading,meaning,example,example_translation}; khi xuất thêm cột {@code uid}
 * ở cuối để sửa chữ của từ mà không mất tiến độ. Đọc dễ tính như app: có hoặc không có dòng tiêu đề (không có thì 2 cột
 * là từ, nghĩa), tên cột tiếng Anh hoặc tiếng Việt, thêm được cột {@code pos}. Cột không có trong tệp thì giữ giá trị
 * cũ của từ.
 */
public final class WordCsv {
    public static final List<String> COLUMNS = List.of("term", "reading", "meaning", "example", "example_translation");
    /**
     * Cột khi xuất: mẫu của app, thêm uid ở cuối (đọc theo vị trí vẫn lấy đúng 5 cột đầu).
     */
    public static final List<String> EXPORT =
            List.of("term", "reading", "meaning", "example", "example_translation", "uid");
    static final String UID = "uid";
    static final String TERM = "term";
    static final String READING = "reading";
    static final String POS = "pos";
    static final String MEANING = "meaning";
    static final String EXAMPLE = "example";
    static final String TRANSLATION = "example_translation";
    private static final Map<String, String> NAMES = names();

    private WordCsv() {
    }

    /**
     * Một dòng đọc được; {@code uid} rỗng là chưa biết uid; {@code columns} là các trường dòng này có;
     * {@code newError} là lỗi nếu dòng hóa ra là từ mới (tệp thiếu cột cần cho từ mới).
     */
    record Line(int line, String uid, Word word, Set<String> columns, String newError) {
    }

    /**
     * Dòng đọc được, lỗi theo dòng và ghi chú (cột bị bỏ qua).
     */
    record Parsed(List<Line> lines, List<CsvImport.RowError> errors, List<String> notes) {
    }

    /**
     * Có BOM để Excel nhận ra UTF-8.
     */
    public static String format(List<Word> words) {
        StringBuilder csv = new StringBuilder(CsvText.BOM).append(CsvText.line(EXPORT));
        for (Word w : words) {
            csv.append(CsvText.line(Arrays.asList(w.term(), w.reading(), w.meaning(), w.example(),
                    w.exampleTranslation(), w.uid())));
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
            List<String> names = header != null ? header : positional(row.cells().size());
            if (header == null && row.cells().size() < 2) {
                errors.add(new CsvImport.RowError(row.line(), "chỉ có một cột; cần ít nhất từ và nghĩa"));
                continue;
            }
            if (header != null && extra(row, header.size())) {
                errors.add(new CsvImport.RowError(row.line(),
                        "nhiều ô hơn dòng tiêu đề; kiểm tra dấu ngăn cách và dấu nháy"));
                continue;
            }
            Map<String, String> cells = new HashMap<>();
            for (int i = 0; i < names.size(); i++) {
                if (names.get(i) != null) {
                    cells.putIfAbsent(names.get(i), row.cell(i));
                }
            }
            Word word = new Word(null, blankToNull(cells.get(TERM)), blankToNull(cells.get(READING)),
                    blankToNull(cells.get(POS)), blankToNull(cells.get(MEANING)), blankToNull(cells.get(EXAMPLE)),
                    blankToNull(cells.get(TRANSLATION)));
            String uid = blankToNull(cells.get(UID));
            String name = word.term() != null ? "\"" + word.term() + "\"" : uid;
            if (word.term() == null && (uid == null || cells.containsKey(TERM))) {
                errors.add(new CsvImport.RowError(row.line(), "thiếu từ (cột term)"));
            } else if (word.meaning() == null && cells.containsKey(MEANING)) {
                errors.add(new CsvImport.RowError(row.line(), "thiếu nghĩa (cột meaning) của " + name));
            } else {
                // Tệp thiếu cột từ hoặc nghĩa: chỉ sửa được từ đã có, cột thiếu giữ giá trị cũ.
                String newError = word.term() == null || word.meaning() == null
                        ? "tệp không có cột " + (word.term() == null ? "term (từ)" : "meaning (nghĩa)")
                        + " nên không thêm được từ mới " + name + "; chỉ sửa được từ đã có trong bộ"
                        : null;
                lines.add(new Line(row.line(), uid, word, Set.copyOf(cells.keySet()), newError));
            }
        }
        return new Parsed(lines, errors, notes);
    }

    /**
     * Tên trường của từng cột nếu dòng đầu là tiêu đề; {@code null} nếu là dữ liệu. Xem {@link #looksLikeHeader}.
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
        if (!looksLikeHeader(first, NAMES)) {
            return null;
        }
        if (!unknown.isEmpty()) {
            notes.add("Bỏ qua cột lạ: " + String.join(", ", unknown));
        }
        return names;
    }

    /**
     * Không có tiêu đề: 2–4 cột là từ, nghĩa, ví dụ, dịch ví dụ; từ 5 cột là mẫu của app. Cột thừa bỏ qua.
     */
    private static List<String> positional(int size) {
        return size >= COLUMNS.size() ? COLUMNS : List.of(TERM, MEANING, EXAMPLE, TRANSLATION).subList(0,
                Math.min(Math.max(size, 2), 4));
    }

    /**
     * Dòng đầu là tiêu đề khi tên cột của nó chỉ tới ít nhất hai trường khác nhau, hoặc một trường nếu dòng chỉ có một
     * ô. Nhờ vậy dòng dữ liệu như {@code word,từ} hay {@code example,ví dụ} (cả hai ô cùng chỉ một trường) không bị
     * nuốt làm tiêu đề. Tên một chữ cái (lựa chọn "a", "b" của câu hỏi) không tính.
     */
    static boolean looksLikeHeader(CsvText.Row first, Map<String, String> names) {
        Set<String> fields = new HashSet<>();
        for (String cell : first.cells()) {
            String name = CsvText.columnName(cell);
            String field = names.get(name);
            if (field != null && name.length() > 1) {
                fields.add(field);
            }
        }
        long cells = first.cells().stream().filter(c -> !c.isBlank()).count();
        return fields.size() >= 2 || fields.size() == 1 && cells == 1;
    }

    private static boolean extra(CsvText.Row row, int size) {
        return row.cells().subList(Math.min(size, row.cells().size()), row.cells().size()).stream()
                .anyMatch(c -> !c.isBlank());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static Map<String, String> names() {
        Map<String, String> names = new HashMap<>();
        put(names, UID, "uid", "mã_từ");
        put(names, TERM, "term", "word", "front", "vocabulary", "vocab", "english", "từ", "từ_vựng", "tu", "tu_vung",
                "từ_mới", "expression", "kanji");
        put(names, READING, "reading", "ipa", "phonetic", "pronunciation", "phiên_âm", "phien_am", "kana",
                "furigana", "cách_đọc");
        put(names, POS, "pos", "part_of_speech", "từ_loại", "tu_loai", "loại_từ");
        put(names, MEANING, "meaning", "meaning_vi", "definition", "back", "vietnamese", "nghĩa", "nghia",
                "tiếng_việt", "dịch_nghĩa", "định_nghĩa");
        put(names, EXAMPLE, "example", "sentence", "example_sentence", "ví_dụ", "vi_du", "câu_ví_dụ");
        put(names, TRANSLATION, "example_translation", "translation", "sentence_translation", "dịch_ví_dụ",
                "nghĩa_ví_dụ", "dịch_câu", "example_meaning");
        return names;
    }

    private static void put(Map<String, String> names, String field, String... aliases) {
        for (String alias : aliases) {
            names.put(alias, field);
        }
    }
}
