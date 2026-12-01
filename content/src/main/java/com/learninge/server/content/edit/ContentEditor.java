package com.learninge.server.content.edit;

import com.learninge.server.content.domain.ContentBundle;
import com.learninge.server.content.domain.ContentBundle.Deck;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentBundle.Word;
import com.learninge.server.content.domain.ContentLock;
import com.learninge.server.content.domain.ContentValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import tools.jackson.databind.json.JsonMapper;

/**
 * Sửa một bộ từ theo đúng luật nội dung: cấp uid cho từ mới, tăng version khi nội dung đổi, kiểm toàn bộ rồi mới trả tệp
 * để ghi. Hàm thuần, dùng chung cho {@code tools/content.ps1} và trang admin.
 */
public final class ContentEditor {
    private static final Pattern CODE = Pattern.compile("[A-Z][0-9]{2,3}");
    private static final JsonMapper JSON = JsonMapper.shared();

    private ContentEditor() {
    }

    /**
     * Một dòng thay đổi: {@code +} thêm, {@code ~} sửa, {@code -} xóa.
     */
    public record Change(char kind, String uid, String term) {
        @Override
        public String toString() {
            return kind + " " + uid + " " + term;
        }
    }

    /**
     * Bộ đã sửa và {@code content.lock} mới, sẵn sàng ghi.
     */
    public record Saved(DeckFile deck, ContentLock lock, List<Change> changes, List<String> warnings) {
        public String deckJson() {
            return json(deck);
        }

        public String lockText() {
            return lock.render();
        }
    }

    /**
     * Nội dung không hợp lệ; không ghi gì.
     */
    public static final class Rejected extends IllegalArgumentException {
        private final List<String> errors;

        public Rejected(List<String> errors) {
            super("Chưa ghi gì:\n - " + String.join("\n - ", errors));
            this.errors = List.copyOf(errors);
        }

        public List<String> errors() {
            return errors;
        }
    }

    /**
     * Thay bộ {@code edited.deck().code()} (hoặc thêm nếu chưa có) bằng {@code edited}. Từ có {@code uid} rỗng là từ
     * mới; từ có trong bộ cũ mà không còn trong {@code edited} là từ bị xóa. {@code version} trong {@code edited} được
     * bỏ qua và tính lại.
     */
    public static Saved save(ContentBundle bundle, ContentLock lock, DeckFile edited) {
        String code = edited.deck().code();
        DeckFile old =
                bundle.decks().stream().filter(d -> d.deck().code().equals(code)).findFirst().orElse(null);
        if (old == null && (code == null || !CODE.matcher(code).matches() || lock.items().containsKey(code))) {
            throw new Rejected(List.of(code + ": mã bộ mới phải dạng T16 và chưa từng dùng"));
        }
        List<Word> words = withUids(code, edited.words(), lock, old == null ? List.of() : old.words());
        int version = old == null ? 1 : old.deck().version();
        DeckFile draft = new DeckFile(withVersion(edited.deck(), version), edited.source(), words);
        ContentLock.Item locked = lock.items().get(code);
        if (locked != null && !ContentLock.hash(draft).equals(locked.hash())) {
            version = Math.max(version, locked.version() + 1);
        }
        DeckFile changed = new DeckFile(withVersion(edited.deck(), version), edited.source(), words);
        if (old != null && sameFile(old, changed)) {
            throw new Rejected(List.of(code + ": không có gì thay đổi"));
        }

        List<DeckFile> decks = new ArrayList<>(bundle.decks().stream().map(d -> d == old ? changed : d).toList());
        if (old == null) {
            decks.add(changed);
        }
        ContentBundle after = new ContentBundle(bundle.languages(), decks, bundle.exams());
        List<String> errors = new ArrayList<>(ContentValidator.validate(after));
        ContentLock.Update update = lock.update(after);
        errors.addAll(update.errors());
        if (!errors.isEmpty()) {
            throw new Rejected(errors);
        }
        return new Saved(changed, update.lock(), changes(old == null ? List.of() : old.words(), words),
                update.warnings());
    }

    /**
     * Cấp uid {@code T05-0042} cho từ chưa có, tiếp sau số lớn nhất từng dùng, kể cả của từ đã xóa.
     */
    public static List<Word> withUids(String code, List<Word> words, ContentLock lock, List<Word> old) {
        int next = lock.nextNumber(code);
        for (Word word : old) {
            next = Math.max(next, number(code, word.uid()) + 1);
        }
        for (Word word : words) {
            if (word.uid() != null) {
                next = Math.max(next, number(code, word.uid()) + 1);
            }
        }
        List<Word> result = new ArrayList<>();
        for (Word w : words) {
            String uid = w.uid() != null ? w.uid() : "%s-%04d".formatted(code, next++);
            result.add(
                    new Word(uid, w.term(), w.reading(), w.pos(), w.meaning(), w.example(), w.exampleTranslation()));
        }
        return result;
    }

    static List<Change> changes(List<Word> before, List<Word> after) {
        Map<String, Word> old = byUid(before);
        Map<String, Word> now = byUid(after);
        List<Change> changes = new ArrayList<>();
        now.forEach(
                (uid, word) -> {
                    if (!old.containsKey(uid)) {
                        changes.add(new Change('+', uid, word.term()));
                    } else if (!old.get(uid).equals(word)) {
                        changes.add(new Change('~', uid, word.term()));
                    }
                });
        old.forEach(
                (uid, word) -> {
                    if (!now.containsKey(uid)) {
                        changes.add(new Change('-', uid, word.term()));
                    }
                });
        return changes;
    }

    private static boolean sameFile(DeckFile a, DeckFile b) {
        return a.deck().equals(b.deck()) && Objects.equals(a.source(), b.source()) && a.words().equals(b.words());
    }

    private static int number(String code, String uid) {
        if (uid == null || !uid.matches(Pattern.quote(code) + "-[0-9]{4}")) {
            throw new Rejected(List.of("uid sai: " + uid + " (từ mới thì để trống ô uid)"));
        }
        return Integer.parseInt(uid.substring(code.length() + 1));
    }

    private static Map<String, Word> byUid(List<Word> words) {
        return words.stream()
                .collect(Collectors.toMap(Word::uid, Function.identity(), (a, b) -> a, TreeMap::new));
    }

    public static Deck withVersion(Deck d, int version) {
        return new Deck(
                d.code(), version, d.name(), d.nameEn(), d.description(), d.language(), d.icon(), d.level(),
                d.examTag(), d.sortOrder(), d.retired());
    }

    /**
     * Mỗi từ một dòng để diff trong PR đọc được.
     */
    public static String json(DeckFile file) {
        Deck d = file.deck();
        List<String> fields = new ArrayList<>();
        field(fields, "code", d.code(), true);
        field(fields, "version", d.version(), true);
        field(fields, "name", d.name(), true);
        field(fields, "name_en", d.nameEn(), true);
        field(fields, "description", d.description(), true);
        field(fields, "language", d.language(), true);
        field(fields, "icon", d.icon(), true);
        field(fields, "level", d.level(), true);
        field(fields, "exam_tag", d.examTag(), true);
        field(fields, "sort_order", d.sortOrder(), true);
        field(fields, "retired", d.retired(), false);
        return "{\n  \"deck\": {\n    " + String.join(",\n    ", fields) + "\n  },\n  \"source\": "
                + JSON.writeValueAsString(file.source()) + ",\n  \"words\": [\n    "
                + file.words().stream().map(ContentEditor::json).collect(Collectors.joining(",\n    "))
                + "\n  ]\n}\n";
    }

    private static String json(Word w) {
        List<String> fields = new ArrayList<>();
        field(fields, "uid", w.uid(), true);
        field(fields, "term", w.term(), true);
        field(fields, "reading", w.reading(), false);
        field(fields, "pos", w.pos(), false);
        field(fields, "meaning", w.meaning(), true);
        field(fields, "example", w.example(), false);
        field(fields, "example_translation", w.exampleTranslation(), false);
        return "{" + String.join(", ", fields) + "}";
    }

    private static void field(List<String> fields, String name, Object value, boolean always) {
        if (always || value != null) {
            fields.add("\"" + name + "\": " + JSON.writeValueAsString(value));
        }
    }
}
