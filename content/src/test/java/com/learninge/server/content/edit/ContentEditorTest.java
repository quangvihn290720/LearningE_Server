package com.learninge.server.content.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.learninge.server.content.domain.ContentBundle;
import com.learninge.server.content.domain.ContentBundle.Deck;
import com.learninge.server.content.domain.ContentBundle.DeckFile;
import com.learninge.server.content.domain.ContentBundle.Exam;
import com.learninge.server.content.domain.ContentBundle.Question;
import com.learninge.server.content.domain.ContentBundle.Word;
import com.learninge.server.content.domain.ContentLock;
import com.learninge.server.content.service.ContentReader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ContentEditorTest {
    private ContentBundle bundle;
    private ContentLock lock;

    @BeforeEach
    void readRealContent() throws IOException {
        Path directory = Path.of(System.getProperty("content.dir"));
        bundle = ContentReader.read(directory);
        lock = ContentLock.parse(Files.readString(directory.resolve("content.lock")));
    }

    private DeckFile deck(String code) {
        return bundle.decks().stream().filter(d -> d.deck().code().equals(code)).findFirst().orElseThrow();
    }

    private static Word word(String uid, String term, String meaning) {
        return new Word(uid, term, null, null, meaning, null, null);
    }

    @Test
    void addEditDeleteGivesNewUidsBumpsVersionAndReportsEachChange() {
        DeckFile t05 = deck("T05");
        List<Word> words = new ArrayList<>(t05.words());
        Word first = words.removeFirst();
        Word second = words.getFirst();
        words.set(0, new Word(second.uid(), second.term(), second.reading(), second.pos(), "nghĩa mới",
                second.example(), second.exampleTranslation()));
        words.add(word(null, "zeppelin", "khí cầu"));

        ContentEditor.Saved saved = ContentEditor.save(bundle, lock, new DeckFile(t05.deck(), t05.source(), words));

        assertThat(saved.deck().deck().version()).isEqualTo(lock.items().get("T05").version() + 1);
        Word added = saved.deck().words().getLast();
        assertThat(added.uid()).isEqualTo("T05-%04d".formatted(lock.nextNumber("T05")));
        assertThat(saved.changes())
                .extracting(ContentEditor.Change::toString)
                .containsExactlyInAnyOrder(
                        "~ " + second.uid() + " " + second.term(),
                        "+ " + added.uid() + " zeppelin",
                        "- " + first.uid() + " " + first.term());
        assertThat(saved.lock().words().get(first.uid()).active()).isFalse();
        assertThat(saved.lock().items().get("T05").version()).isEqualTo(saved.deck().deck().version());
    }

    @Test
    void savingTheSameDeckIsRejected() {
        DeckFile t05 = deck("T05");
        assertThatThrownBy(() -> ContentEditor.save(bundle, lock, t05))
                .isInstanceOf(ContentEditor.Rejected.class)
                .hasMessageContaining("không có gì thay đổi");
    }

    @Test
    void uidOfDeletedWordCannotComeBackAsAnotherWord() {
        DeckFile t05 = deck("T05");
        Word gone = t05.words().getFirst();
        List<Word> without = new ArrayList<>(t05.words().subList(1, t05.words().size()));
        ContentEditor.Saved deleted = ContentEditor.save(bundle, lock, new DeckFile(t05.deck(), t05.source(), without));
        ContentBundle after = replace(deleted.deck());

        List<Word> reused = new ArrayList<>(deleted.deck().words());
        reused.add(word(gone.uid(), "something else", "khác hẳn"));
        DeckFile edited = new DeckFile(deleted.deck().deck(), t05.source(), reused);

        assertThatThrownBy(() -> ContentEditor.save(after, deleted.lock(), edited))
                .isInstanceOf(ContentEditor.Rejected.class)
                .hasMessageContaining("không được dùng lại");
    }

    @Test
    void newDeckStartsAtVersionOneWithFreshUids() {
        // T999: mã admin không bao giờ gợi ý, nên không đụng bộ thật dù nội dung thật thêm bộ mới.
        assertThat(lock.items()).doesNotContainKey("T999");
        Deck deck = new Deck("T999", 99, "Thời tiết", "Weather", null, "en", null, "A1", null, 116, null);
        DeckFile edited = new DeckFile(deck, "Tự soạn", List.of(word(null, "rain", "mưa"), word(null, "snow", "tuyết")));

        ContentEditor.Saved saved = ContentEditor.save(bundle, lock, edited);

        assertThat(saved.deck().deck().version()).isEqualTo(1);
        assertThat(saved.deck().words()).extracting(Word::uid).containsExactly("T999-0001", "T999-0002");
        assertThat(saved.lock().items()).containsKey("T999");
        assertThat(saved.changes()).hasSize(2);
    }

    @Test
    void newDeckNeedsAValidUnusedCode() {
        Deck bad = new Deck("t16", 1, "x", "x", null, "en", null, "A1", null, 116, null);
        assertThatThrownBy(() -> ContentEditor.save(bundle, lock, new DeckFile(bad, "", List.of())))
                .isInstanceOf(ContentEditor.Rejected.class)
                .hasMessageContaining("mã bộ mới");
    }

    @Test
    void invalidWordIsRejectedWithTheValidatorsMessage() {
        DeckFile t05 = deck("T05");
        List<Word> words = new ArrayList<>(t05.words());
        words.add(word(null, "x".repeat(51), "quá dài"));

        assertThatThrownBy(() -> ContentEditor.save(bundle, lock, new DeckFile(t05.deck(), t05.source(), words)))
                .isInstanceOfSatisfying(
                        ContentEditor.Rejected.class, e -> assertThat(e.errors()).isNotEmpty());
    }

    @Test
    void wrongUidFormatIsRejected() {
        DeckFile t05 = deck("T05");
        List<Word> words = new ArrayList<>(t05.words());
        words.add(word("T06-0001", "lost", "lạc bộ"));

        assertThatThrownBy(() -> ContentEditor.save(bundle, lock, new DeckFile(t05.deck(), t05.source(), words)))
                .isInstanceOf(ContentEditor.Rejected.class)
                .hasMessageContaining("uid sai");
    }

    @Test
    void writtenJsonReadsBackToTheSameDeck(@org.junit.jupiter.api.io.TempDir Path copy) throws IOException {
        Path source = Path.of(System.getProperty("content.dir"));
        Files.createDirectories(copy.resolve("decks"));
        Files.copy(source.resolve("languages.json"), copy.resolve("languages.json"));
        Files.copy(source.resolve("exams.json"), copy.resolve("exams.json"));
        DeckFile t05 = deck("T05");
        List<Word> words = new ArrayList<>(t05.words());
        words.add(new Word(null, "quote \"it\"", "ˈkwoʊt", "danh từ", "trích, dấu phẩy, chấm phẩy;", "Say \"hi\".", "Nói \"chào\"."));
        ContentEditor.Saved saved = ContentEditor.save(bundle, lock, new DeckFile(t05.deck(), t05.source(), words));
        Files.writeString(copy.resolve("decks/T05.json"), saved.deckJson());

        assertThat(ContentReader.read(copy).decks()).containsExactly(saved.deck());
    }

    // --- Đề thi ----------------------------------------------------------------------------------

    private String examsSource() throws IOException {
        Path directory = Path.of(System.getProperty("content.dir"));
        return ContentReader.exams(Files.readString(directory.resolve("exams.json"))).source();
    }

    private static Exam withQuestions(Exam e, List<Question> questions) {
        return new Exam(e.code(), e.version(), e.examTag(), e.title(), e.partLabel(), e.durationSec(),
                e.description(), e.sortOrder(), questions, e.retired());
    }

    /** Lời cảnh báo chỉ liệt kê tối đa 5 câu đầu bị lùi số. */
    private static String shifts(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(n -> "câu " + n + " → " + (n - 1))
                .collect(Collectors.joining(", "));
    }

    private static Question question(String text, int correct) {
        return new Question(0, null, text, List.of("one", "two", "three", "four"), correct, null, null, null);
    }

    @Test
    void writingTheExamsUnchangedGivesTheSameFile() throws IOException {
        Path directory = Path.of(System.getProperty("content.dir"));
        assertThat(ContentEditor.examsJson(examsSource(), bundle.exams()))
                .isEqualTo(Files.readString(directory.resolve("exams.json")));
    }

    @Test
    void editingAnExamRenumbersBumpsVersionAndListsEachQuestion() throws IOException {
        Exam e01 = bundle.exams().getFirst();
        List<Question> questions = new ArrayList<>(e01.questions());
        Question removed = questions.removeFirst();
        Question first = questions.getFirst();
        questions.set(0, new Question(first.number(), first.passage(), first.question(), first.options(), 3,
                "Sửa đáp án.", first.deckCode(), first.term()));
        questions.add(question("Which one is a number?", 0));

        ContentEditor.SavedExam saved = ContentEditor.saveExam(bundle, lock, examsSource(),
                withQuestions(e01, questions));

        assertThat(saved.exam().version()).isEqualTo(lock.items().get("E01").version() + 1);
        int count = e01.questions().size();
        assertThat(saved.exam().questions()).extracting(Question::number)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, count).boxed().toList());
        assertThat(saved.changes()).extracting(ContentEditor.Change::toString).containsExactly(
                "~ câu 1 " + first.question(),
                "+ câu " + count + " Which one is a number?",
                "- câu 1 " + removed.question());
        // Xóa câu 1 làm mọi câu sau lùi một số: câu trả lời cũ sẽ nằm cạnh câu hỏi khác.
        assertThat(saved.warnings()).noneMatch(w -> w.contains("bớt"))
                .anyMatch(w -> w.contains(shifts(2, Math.min(count, 6)))
                        && w.contains("nằm cạnh câu hỏi khác") && w.contains("tạo đề mới rồi ẩn đề này"));
        assertThat(saved.lock().items().get("E01").version()).isEqualTo(saved.exam().version());
        assertThat(ContentReader.exams(saved.examsJson()).tests())
                .containsExactlyElementsOf(bundle.exams().stream().map(e -> e == e01 ? saved.exam() : e).toList());
    }

    @Test
    void removingTheLastQuestionsOnlyWarnsAboutLostAnswers() throws IOException {
        Exam e01 = bundle.exams().getFirst();
        ContentEditor.SavedExam saved = ContentEditor.saveExam(bundle, lock, examsSource(),
                withQuestions(e01, e01.questions().subList(0, 2)));
        int count = e01.questions().size();
        assertThat(saved.warnings()).singleElement().asString().contains("bớt từ " + count + " còn 2 câu");
        assertThat(saved.changes()).hasSize(count - 2).allMatch(c -> c.kind() == '-');
    }

    @Test
    void deletingAMiddleQuestionWarnsAboutTheQuestionsAfterIt() throws IOException {
        Exam e01 = bundle.exams().getFirst();
        List<Question> questions = new ArrayList<>(e01.questions());
        questions.remove(2);
        ContentEditor.SavedExam saved = ContentEditor.saveExam(bundle, lock, examsSource(),
                withQuestions(e01, questions));
        assertThat(saved.warnings()).hasSize(2)
                .anyMatch(w -> w.contains(shifts(4, Math.min(questions.size() + 1, 8)))
                        && !w.contains("câu 2 →"))
                .anyMatch(w -> w.contains("bớt từ " + e01.questions().size() + " còn " + questions.size()));
    }

    @Test
    void reorderingQuestionsWarnsEvenWithoutContentChanges() throws IOException {
        Exam e01 = bundle.exams().getFirst();
        List<Question> questions = new ArrayList<>(e01.questions());
        questions.add(questions.removeFirst());
        ContentEditor.SavedExam saved = ContentEditor.saveExam(bundle, lock, examsSource(),
                withQuestions(e01, questions));
        assertThat(saved.changes()).containsExactly(ContentEditor.Change.REORDERED);
        assertThat(saved.changes().getFirst()).hasToString("đổi thứ tự câu");
        assertThat(saved.exam().version()).isEqualTo(lock.items().get("E01").version() + 1);
        assertThat(saved.warnings()).singleElement().asString().contains("câu 1 → " + questions.size());
    }

    @Test
    void editingAQuestionInPlaceDoesNotWarn() throws IOException {
        Exam e01 = bundle.exams().getFirst();
        List<Question> questions = new ArrayList<>(e01.questions());
        Question third = questions.get(2);
        questions.set(2, new Question(3, third.passage(), third.question(), third.options(),
                (third.correctIndex() + 1) % 4, "Sửa giải thích.", third.deckCode(), third.term()));
        ContentEditor.SavedExam saved = ContentEditor.saveExam(bundle, lock, examsSource(),
                withQuestions(e01, questions));
        assertThat(saved.warnings()).isEmpty();
    }

    @Test
    void newExamStartsAtVersionOneAndNeedsAnUnusedCode() throws IOException {
        // Mã kế tiếp chưa từng dùng trong content.lock thật (E04 khi đã có E01..E03).
        int last = lock.items().keySet().stream().filter(c -> c.matches("E[0-9]{2,3}"))
                .mapToInt(c -> Integer.parseInt(c.substring(1))).max().orElse(0);
        String code = "E%02d".formatted(last + 1);
        Exam fresh = new Exam(code, 7, "IELTS", "Đề thử của test", "Reading", 1200, null, 99,
                List.of(question("Pick one", 1)), null);
        ContentEditor.SavedExam saved = ContentEditor.saveExam(bundle, lock, examsSource(), fresh);
        assertThat(saved.exam().version()).isEqualTo(1);
        assertThat(saved.exam().questions().getFirst().number()).isEqualTo(1);
        List<Exam> written = ContentReader.exams(saved.examsJson()).tests();
        assertThat(written.subList(0, written.size() - 1)).isEqualTo(bundle.exams());
        assertThat(written.getLast().code()).isEqualTo(code);

        for (String badCode : List.of("T05", "X99", "e02")) {
            Exam bad = new Exam(badCode, 1, "IELTS", "x", null, 600, null, 2, List.of(question("Pick", 1)), null);
            assertThatThrownBy(() -> ContentEditor.saveExam(bundle, lock, "", bad))
                    .isInstanceOf(ContentEditor.Rejected.class)
                    .hasMessageContaining("mã đề mới");
        }
    }

    @Test
    void invalidOrUnchangedExamsAreRejected() throws IOException {
        Exam e01 = bundle.exams().getFirst();
        assertThatThrownBy(() -> ContentEditor.saveExam(bundle, lock, examsSource(), e01))
                .hasMessageContaining("không có gì thay đổi");

        Question broken = new Question(0, null, "Thiếu lựa chọn", null, 0, null, null, null);
        assertThatThrownBy(() -> ContentEditor.saveExam(bundle, lock, examsSource(),
                withQuestions(e01, List.of(broken))))
                .isInstanceOfSatisfying(ContentEditor.Rejected.class,
                        e -> assertThat(e.errors()).anyMatch(m -> m.contains("phải có 4 lựa chọn")));
    }

    private ContentBundle replace(DeckFile changed) {
        List<DeckFile> decks = bundle.decks().stream()
                .map(d -> d.deck().code().equals(changed.deck().code()) ? changed : d)
                .toList();
        return new ContentBundle(bundle.languages(), decks, bundle.exams());
    }
}
