package com.learninge.server.content.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.learninge.server.content.domain.ContentBundle.Question;
import com.learninge.server.content.domain.ContentBundle.Word;
import com.learninge.server.content.edit.CsvImport.Mode;
import com.learninge.server.content.edit.CsvImport.Result;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvImportTest {
    private static final List<Word> DECK = List.of(
            new Word("T05-0001", "apple", "/ˈæp.əl/", "danh từ", "quả táo", "I eat an apple.", "Tôi ăn táo."),
            new Word("T05-0002", "bread", null, "danh từ", "bánh mì", null, null),
            new Word("T05-0003", "milk", null, null, "sữa", null, null));
    private static final List<Question> EXAM = List.of(
            new Question(1, null, "Please submit the report before the ___.",
                    List.of("deadline", "invoice", "applicant", "budget"), 0, "deadline = hạn chót.", "X01",
                    "deadline"),
            new Question(2, null, "She ___ her emails every morning.", List.of("check", "checks", "checking", "to"),
                    1, null, null, null));

    private static Result<Word> words(String csv, Mode mode) {
        return CsvImport.words(csv, DECK, "en", mode);
    }

    // --- Bộ từ -----------------------------------------------------------------------------------

    @Test
    void appTemplateAddsNewWordsAndEditsMatchingOnesKeepingTheirUid() {
        Result<Word> result = words("""
                term,reading,meaning,example,example_translation
                Apple,/ˈæp.əl/,trái táo,I eat an apple.,Tôi ăn táo.
                zeppelin,,khí cầu,,
                """, Mode.ADD);

        assertThat(result.errors()).isEmpty();
        assertThat(result.count('+')).isEqualTo(1);
        assertThat(result.count('~')).isEqualTo(1);
        assertThat(result.count('-')).isZero();
        Word apple = result.items().getFirst();
        assertThat(apple.uid()).isEqualTo("T05-0001");
        assertThat(apple.meaning()).isEqualTo("trái táo");
        // Cột pos không có trong tệp: giữ nguyên.
        assertThat(apple.pos()).isEqualTo("danh từ");
        assertThat(result.items()).extracting(Word::term).containsExactly("Apple", "bread", "milk", "zeppelin");
        assertThat(result.items().getLast().uid()).isNull();
        assertThat(result.rows().getFirst().line()).isEqualTo(2);
    }

    @Test
    void replaceModeRemovesWordsMissingFromTheFile() {
        Result<Word> result = words("term,meaning\nmilk,sữa\nbread,bánh mì\n", Mode.REPLACE);

        assertThat(result.errors()).isEmpty();
        assertThat(result.items()).extracting(Word::uid).containsExactly("T05-0003", "T05-0002");
        assertThat(result.unchanged()).isEqualTo(2);
        assertThat(result.rows()).singleElement().satisfies(r -> {
            assertThat(r.kind()).isEqualTo('-');
            assertThat(r.item().term()).isEqualTo("apple");
        });
    }

    @Test
    void bomSemicolonsAndTabsAreRead() {
        for (String csv : List.of("﻿term;meaning\r\nzeppelin;\"khí cầu; to\"\r\n",
                "term\tmeaning\nzeppelin\tkhí cầu; to\n")) {
            Result<Word> result = words(csv, Mode.ADD);
            assertThat(result.errors()).isEmpty();
            assertThat(result.items().getLast().term()).isEqualTo("zeppelin");
            assertThat(result.items().getLast().meaning()).isEqualTo("khí cầu; to");
        }
    }

    @Test
    void withoutAHeaderTwoColumnsAreTermAndMeaningAndFiveAreTheAppTemplate() {
        Result<Word> two = words("zeppelin,khí cầu\nkite,cái diều\n", Mode.ADD);
        assertThat(two.errors()).isEmpty();
        assertThat(two.count('+')).isEqualTo(2);

        Result<Word> five = words("kite,/kaɪt/,cái diều,Fly a kite.,Thả diều.\n", Mode.ADD);
        assertThat(five.items().getLast())
                .isEqualTo(new Word(null, "kite", "/kaɪt/", null, "cái diều", "Fly a kite.", "Thả diều."));
    }

    @Test
    void badRowsAreReportedWithTheirLineNumbers() {
        Result<Word> result = words("""
                term,meaning
                zeppelin,khí cầu
                ,thiếu từ
                kite,
                zeppelin,lặp lại
                a,b,c
                """, Mode.ADD);

        assertThat(result.errors()).extracting(CsvImport.RowError::toString).containsExactly(
                "Dòng 3: thiếu từ (cột term)",
                "Dòng 4: thiếu nghĩa (cột meaning) của \"kite\"",
                "Dòng 5: trùng với dòng 2",
                "Dòng 6: nhiều ô hơn dòng tiêu đề; kiểm tra dấu ngăn cách và dấu nháy");
        assertThat(words("one\n", Mode.ADD).errors()).singleElement().asString().contains("một cột");
    }

    @Test
    void uidColumnFromTheToolMatchesByUid() {
        Result<Word> result = words("""
                uid,term,reading,pos,meaning,example,example_translation
                T05-0002,toast,,,bánh mì nướng,,
                T09-0001,lost,,,lạc,,
                """, Mode.ADD);

        assertThat(result.items().get(1).uid()).isEqualTo("T05-0002");
        assertThat(result.items().get(1).term()).isEqualTo("toast");
        assertThat(result.errors()).singleElement().asString().startsWith("Dòng 3: uid T09-0001");
    }

    @Test
    void unknownColumnsAreSkippedWithANote() {
        Result<Word> result = words("term,meaning,tags\nkite,cái diều,đồ chơi\n", Mode.ADD);
        assertThat(result.errors()).isEmpty();
        assertThat(result.notes()).containsExactly("Bỏ qua cột lạ: tags");
    }

    @Test
    void emptyFilesAndOpenQuotesAreRefused() {
        assertThatThrownBy(() -> words("﻿\n\n", Mode.ADD)).hasMessageContaining("không có dòng");
        assertThatThrownBy(() -> words("term,meaning\n\"kite,cái diều\n", Mode.ADD))
                .hasMessageContaining("Dòng 2 thiếu dấu nháy");
        assertThatThrownBy(() -> Mode.of("merge")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exportUsesTheAppColumnsAndReadsBack() {
        String csv = WordCsv.format(DECK);
        assertThat(csv).startsWith("﻿term,reading,meaning,example,example_translation\r\n");
        Result<Word> result = words(csv, Mode.REPLACE);
        assertThat(result.errors()).isEmpty();
        assertThat(result.items()).isEqualTo(DECK);
        assertThat(result.rows()).isEmpty();
    }

    // --- Đề thi ----------------------------------------------------------------------------------

    @Test
    void questionsAreAddedEditedAndRenumbered() {
        Result<Question> result = CsvImport.questions("""
                question,option_a,option_b,option_c,option_d,correct,explanation
                She ___ her emails every morning.,check,checks,checking,to,b,Hiện tại đơn.
                The ___ was increased.,deadline,budget,colleague,schedule,B,budget = ngân sách
                """, EXAM, Mode.ADD);

        assertThat(result.errors()).isEmpty();
        assertThat(result.items()).extracting(Question::number).containsExactly(1, 2, 3);
        assertThat(result.items().get(1).explanation()).isEqualTo("Hiện tại đơn.");
        assertThat(result.items().get(2).correctIndex()).isEqualTo(1);
        // Từ được gắn giữ nguyên với câu cũ.
        assertThat(result.items().getFirst().deckCode()).isEqualTo("X01");
        assertThat(result.rows()).extracting(CsvImport.Row::kind).containsExactly('~', '+');
        assertThat(result.rows().get(1).item().number()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "a", "1", " A "})
    void correctAcceptsLettersAndNumbers(String correct) {
        Result<Question> result = CsvImport.questions(
                "Q?;x;y;z;w;" + correct + ";\n", List.of(), Mode.REPLACE);
        assertThat(result.errors()).isEmpty();
        assertThat(result.items().getFirst().correctIndex()).isZero();
    }

    @Test
    void badQuestionRowsAreReportedWithTheirLineNumbers() {
        Result<Question> result = CsvImport.questions("""
                ﻿question;option_a;option_b;option_c;option_d;correct;explanation
                Good?;a;b;c;d;D;
                Wrong letter?;a;b;c;d;E;
                No answer?;a;b;c;d;;
                Missing option?;a;b;;d;A;
                Same options?;a;a;c;d;A;
                ;a;b;c;d;A;
                Good?;a;b;c;d;A;
                """, EXAM, Mode.ADD);

        assertThat(result.errors()).extracting(CsvImport.RowError::toString).containsExactly(
                "Dòng 3: đáp án đúng phải là A, B, C hoặc D (hoặc 1–4), đang là \"E\"",
                "Dòng 4: thiếu đáp án đúng (cột correct: A, B, C hoặc D)",
                "Dòng 5: thiếu lựa chọn C (cột option_c)",
                "Dòng 6: 4 lựa chọn phải khác nhau",
                "Dòng 7: thiếu câu hỏi (cột question)",
                "Dòng 8: trùng với dòng 2");
        assertThat(CsvImport.questions("Q?,a,b,c\n", EXAM, Mode.ADD).errors())
                .singleElement().asString().startsWith("Dòng 1: cần 6 hoặc 7 cột");
    }

    @Test
    void questionExportReadsBackUnchanged() {
        String csv = QuestionCsv.format(EXAM);
        assertThat(csv).startsWith("﻿question,option_a,option_b,option_c,option_d,correct,explanation\r\n")
                .contains(",A,deadline = hạn chót.");
        Result<Question> result = CsvImport.questions(csv, EXAM, Mode.REPLACE);
        assertThat(result.errors()).isEmpty();
        assertThat(result.items()).isEqualTo(EXAM);
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void replacingQuestionsRemovesTheRest() {
        Result<Question> result = CsvImport.questions(
                "Brand new?,a,b,c,d,4,\n", EXAM, Mode.REPLACE);
        assertThat(result.items()).singleElement().satisfies(q -> {
            assertThat(q.number()).isEqualTo(1);
            assertThat(q.correctIndex()).isEqualTo(3);
        });
        assertThat(result.count('-')).isEqualTo(2);
    }
}
