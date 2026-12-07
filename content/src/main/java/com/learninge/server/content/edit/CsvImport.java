package com.learninge.server.content.edit;

import com.learninge.server.content.domain.ContentBundle.Question;
import com.learninge.server.content.domain.ContentBundle.Word;
import com.learninge.server.content.domain.TermKey;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Gộp tệp CSV vào danh sách từ của một bộ hoặc câu hỏi của một đề, để xem trước rồi lưu. Hàm thuần.
 *
 * <p>Từ khớp theo uid nếu tệp có cột uid, không thì theo chính từ đó (không kể hoa thường, dấu, như app). Câu hỏi
 * khớp theo nội dung câu hỏi và đoạn văn. Dòng khớp là sửa, dòng không khớp là thêm.</p>
 */
public final class CsvImport {
    private CsvImport() {
    }

    /**
     * {@code ADD}: giữ mọi thứ đang có, thêm và sửa theo tệp. {@code REPLACE}: danh sách mới đúng bằng tệp, thứ gì
     * không có trong tệp bị xóa.
     */
    public enum Mode {
        ADD, REPLACE;

        public static Mode of(String value) {
            if (value == null || value.isBlank() || value.equalsIgnoreCase("add")) {
                return ADD;
            }
            if (value.equalsIgnoreCase("replace")) {
                return REPLACE;
            }
            throw new IllegalArgumentException("Cách nhập phải là add hoặc replace");
        }
    }

    /**
     * Lỗi của một dòng trong tệp.
     */
    public record RowError(int line, String message) {
        @Override
        public String toString() {
            return "Dòng " + line + ": " + message;
        }
    }

    /**
     * Một thay đổi: {@code +} thêm, {@code ~} sửa, {@code -} xóa. {@code line} là 0 với dòng bị xóa.
     */
    public record Row<T>(int line, char kind, T item, T before) {
    }

    /**
     * {@code items} là danh sách sau khi gộp; chỉ dùng được khi {@code errors} rỗng.
     */
    public record Result<T>(List<T> items, List<Row<T>> rows, int unchanged, List<RowError> errors,
                            List<String> notes) {
        public long count(char kind) {
            return rows.stream().filter(r -> r.kind() == kind).count();
        }
    }

    public static Result<Word> words(String csv, List<Word> current, String language, Mode mode) {
        WordCsv.Parsed parsed = WordCsv.parse(csv);
        List<Item<Word>> items = parsed.lines().stream()
                .map(l -> new Item<>(l.line(), l.uid(), l.word(), l.columns()))
                .toList();
        return merge(items, parsed.errors(), parsed.notes(), current, mode, w -> TermKey.of(w.term(), language),
                Word::uid, CsvImport::word);
    }

    public static Result<Question> questions(String csv, List<Question> current, Mode mode) {
        QuestionCsv.Parsed parsed = QuestionCsv.parse(csv);
        List<Item<Question>> items = parsed.lines().stream()
                .map(l -> new Item<>(l.line(), null, l.question(), l.columns()))
                .toList();
        Result<Question> merged = merge(items, parsed.errors(), parsed.notes(), current, mode, CsvImport::key,
                q -> null, CsvImport::question);
        // Số câu theo thứ tự mới, liền từ 1.
        Map<Question, Question> numbered = new IdentityHashMap<>();
        List<Question> questions = new ArrayList<>();
        for (Question q : merged.items()) {
            Question renumbered = numbered(q, questions.size() + 1);
            numbered.put(q, renumbered);
            questions.add(renumbered);
        }
        List<Row<Question>> rows = merged.rows().stream()
                .map(r -> new Row<>(r.line(), r.kind(), numbered.getOrDefault(r.item(), r.item()), r.before()))
                .toList();
        return new Result<>(questions, rows, merged.unchanged(), merged.errors(), merged.notes());
    }

    /**
     * Khóa so khớp câu hỏi: đoạn văn và câu hỏi, gộp khoảng trắng, không kể hoa thường.
     */
    static String key(Question q) {
        return normalize(q.passage()) + "\n" + normalize(q.question());
    }

    static Question numbered(Question q, int number) {
        return new Question(number, q.passage(), q.question(), q.options(), q.correctIndex(), q.explanation(),
                q.deckCode(), q.term());
    }

    private static String normalize(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private record Item<T>(int line, String id, T value, Set<String> columns) {
    }

    private static Word word(Word before, Item<Word> item) {
        Word csv = item.value();
        if (before == null) {
            return csv;
        }
        Set<String> has = item.columns();
        return new Word(before.uid(),
                has.contains(WordCsv.TERM) ? csv.term() : before.term(),
                has.contains(WordCsv.READING) ? csv.reading() : before.reading(),
                has.contains(WordCsv.POS) ? csv.pos() : before.pos(),
                has.contains(WordCsv.MEANING) ? csv.meaning() : before.meaning(),
                has.contains(WordCsv.EXAMPLE) ? csv.example() : before.example(),
                has.contains(WordCsv.TRANSLATION) ? csv.exampleTranslation() : before.exampleTranslation());
    }

    private static Question question(Question before, Item<Question> item) {
        Question csv = item.value();
        if (before == null) {
            return csv;
        }
        Set<String> has = item.columns();
        // Số câu và từ được gắn giữ như cũ; tệp không có các trường này.
        return new Question(before.number(),
                has.contains(QuestionCsv.PASSAGE) ? csv.passage() : before.passage(),
                csv.question(), csv.options(), csv.correctIndex(),
                has.contains(QuestionCsv.EXPLANATION) ? csv.explanation() : before.explanation(),
                before.deckCode(), before.term());
    }

    private static <T> Result<T> merge(List<Item<T>> items, List<RowError> parseErrors, List<String> notes,
                                       List<T> current, Mode mode, Function<T, String> key,
                                       Function<T, String> id, BiFunction<T, Item<T>, T> apply) {
        Map<String, Integer> byKey = new HashMap<>();
        Map<String, Integer> byId = new HashMap<>();
        for (int i = 0; i < current.size(); i++) {
            byKey.putIfAbsent(key.apply(current.get(i)), i);
            String itemId = id.apply(current.get(i));
            if (itemId != null) {
                byId.put(itemId, i);
            }
        }
        List<RowError> errors = new ArrayList<>(parseErrors);
        List<T> result = mode == Mode.ADD ? new ArrayList<>(current) : new ArrayList<>();
        Map<Integer, Integer> matchedAt = new HashMap<>();
        Map<String, Integer> newKeys = new HashMap<>();
        List<Row<T>> rows = new ArrayList<>();
        int unchanged = 0;
        for (Item<T> item : items) {
            Integer at = item.id() != null ? byId.get(item.id()) : byKey.get(key.apply(item.value()));
            if (item.id() != null && at == null) {
                errors.add(new RowError(item.line(), "uid " + item.id() + " không có trong bộ này (từ mới thì để "
                        + "trống ô uid)"));
                continue;
            }
            if (at != null) {
                Integer first = matchedAt.putIfAbsent(at, item.line());
                if (first != null) {
                    errors.add(new RowError(item.line(), "trùng với dòng " + first));
                    continue;
                }
                T before = current.get(at);
                T after = apply.apply(before, item);
                if (mode == Mode.ADD) {
                    result.set(at, after);
                } else {
                    result.add(after);
                }
                if (after.equals(before)) {
                    unchanged++;
                } else {
                    rows.add(new Row<>(item.line(), '~', after, before));
                }
                continue;
            }
            Integer first = newKeys.putIfAbsent(key.apply(item.value()), item.line());
            if (first != null) {
                errors.add(new RowError(item.line(), "trùng với dòng " + first));
                continue;
            }
            T added = apply.apply(null, item);
            result.add(added);
            rows.add(new Row<>(item.line(), '+', added, null));
        }
        if (mode == Mode.REPLACE) {
            for (int i = 0; i < current.size(); i++) {
                if (!matchedAt.containsKey(i)) {
                    rows.add(new Row<>(0, '-', current.get(i), current.get(i)));
                }
            }
        }
        errors.sort(Comparator.comparingInt(RowError::line));
        return new Result<>(List.copyOf(result), List.copyOf(rows), unchanged, List.copyOf(errors),
                List.copyOf(notes));
    }
}
