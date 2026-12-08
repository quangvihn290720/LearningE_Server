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
    void exportUsesTheAppColumnsPlusUidAndReadsBack() {
        String csv = WordCsv.format(DECK);
        assertThat(csv).startsWith("﻿term,reading,meaning,example,example_translation,uid\r\n")
                .contains(",T05-0001\r\n");
        Result<Word> result = words(csv, Mode.REPLACE);
        assertThat(result.errors()).isEmpty();
        assertThat(result.items()).isEqualTo(DECK);
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void fixingTheSpellingOfATermInTheExportKeepsItsUid() {
        String csv = WordCsv.format(DECK).replace("\r\napple,", "\r\napples,");
        Result<Word> result = words(csv, Mode.REPLACE);
        assertThat(result.errors()).isEmpty();
        assertThat(result.rows()).singleElement().satisfies(r -> {
            assertThat(r.kind()).isEqualTo('~');
            assertThat(r.item().uid()).isEqualTo("T05-0001");
            assertThat(r.item().term()).isEqualTo("apples");
        });
        assertThat(result.notes()).isEmpty();
    }

    @Test
    void aRemovedAndAnAddedWordThatLookAlikeAreFlagged() {
        Result<Word> result = words("term,meaning\napples,quả táo\nbread,bánh mì\nmilk,sữa\n", Mode.REPLACE);
        assertThat(result.count('-')).isEqualTo(1);
        assertThat(result.count('+')).isEqualTo(1);
        assertThat(result.notes()).singleElement().asString()
                .contains("\"apple\" (bị xóa)", "\"apples\" (thêm mới, dòng 2)", "giữ cột uid");
        // Cùng nghĩa cũng tính là giống.
        assertThat(words("term,meaning\npomme,quả táo\nbread,bánh mì\nmilk,sữa\n", Mode.REPLACE).notes())
                .hasSize(1);
        assertThat(words("term,meaning\nkite,cái diều\nbread,bánh mì\nmilk,sữa\n", Mode.REPLACE).notes())
                .isEmpty();
    }

    @Test
    void formulaLikeCellsAreEscapedOnExportAndRestoredOnImport() {
        List<Word> risky = List.of(
                new Word("T05-0001", "=SUM(A1:A2)", "@ipa", "danh từ", "+84 là mã Việt Nam", "-ed ending", "'quoted'"),
                new Word("T05-0002", "bread", null, null, "bánh mì", null, null));
        String csv = WordCsv.format(risky);
        assertThat(csv).contains("'=SUM(A1:A2)", "'@ipa", "'+84", "'-ed").doesNotContain(",=SUM");
        Result<Word> back = CsvImport.words(csv, risky, "en", Mode.REPLACE);
        assertThat(back.errors()).isEmpty();
        assertThat(back.items()).isEqualTo(risky);
        assertThat(back.rows()).isEmpty();
    }

    @Test
    void delimiterIsCountedOutsideQuotesAndTiesPreferEvenRowsThenSemicolon() {
        assertThat(CsvText.delimiter("\"a;b;c\",nghĩa\nx,y\n")).isEqualTo(',');
        assertThat(CsvText.delimiter("term;meaning,x\nzeppelin,khí cầu\n")).isEqualTo(',');
        assertThat(CsvText.delimiter("term,meaning;x\nzeppelin;khí cầu\n")).isEqualTo(';');
        assertThat(CsvText.delimiter("a;b,c\nd;e,f\n")).isEqualTo(';');
        assertThat(CsvText.delimiter("only\n")).isEqualTo(',');
    }

    @Test
    void excelSepLineAndCarriageReturnOnlyFilesAreRead() {
        Result<Word> sep = words("sep=;\nterm;meaning\nzeppelin;khí cầu, to\n;thiếu từ\n", Mode.ADD);
        assertThat(sep.items().getLast().meaning()).isEqualTo("khí cầu, to");
        assertThat(sep.errors()).singleElement().asString().startsWith("Dòng 4:");

        Result<Word> mac = words("term,meaning\rkite,cái diều\rzeppelin,khí cầu\r", Mode.ADD);
        assertThat(mac.errors()).isEmpty();
        assertThat(mac.count('+')).isEqualTo(2);
    }

    @Test
    void aHeaderWithoutMeaningOnlyEditsExistingWords() {
        Result<Word> result = words("term,reading\napple,/ˈapl/\nkite,/kaɪt/\n", Mode.ADD);
        assertThat(result.items().getFirst().reading()).isEqualTo("/ˈapl/");
        assertThat(result.items().getFirst().meaning()).isEqualTo("quả táo");
        assertThat(result.errors()).singleElement().asString()
                .startsWith("Dòng 3: tệp không có cột meaning (nghĩa) nên không thêm được từ mới \"kite\"");

        // Chỉ có uid và nghĩa: sửa nghĩa theo uid, giữ nguyên từ.
        Result<Word> byUid = words("uid,nghĩa\nT05-0002,bánh mì gối\n", Mode.ADD);
        assertThat(byUid.errors()).isEmpty();
        assertThat(byUid.items().get(1)).extracting(Word::term, Word::meaning)
                .containsExactly("bread", "bánh mì gối");
    }

    @ParameterizedTest
    @ValueSource(strings = {"word,từ", "example,ví dụ", "term,thuật ngữ", "meaning,nghĩa", "pos,từ loại"})
    void aFirstRowWhoseCellsNameTheSameFieldIsAWordNotAHeader(String first) {
        Result<Word> result = words(first + "\nkite,cái diều\n", Mode.ADD);
        assertThat(result.errors()).isEmpty();
        assertThat(result.count('+')).isEqualTo(2);
        assertThat(result.rows().getFirst().line()).isEqualTo(1);
        assertThat(result.rows().getFirst().item().term()).isEqualTo(first.substring(0, first.indexOf(',')));
    }

    @Test
    void rowsNamingTwoFieldsAreHeaders() {
        assertThat(words("uid,example\nT05-0002,Fresh bread.\n", Mode.ADD).items().get(1).example())
                .isEqualTo("Fresh bread.");
        assertThat(words("term,example\nkite,Fly a kite.\n", Mode.ADD).errors()).singleElement().asString()
                .contains("không có cột meaning");
    }

    @Test
    void aTiedDelimiterPrefersCommaAndSaysItGuessed() {
        Result<Word> result = words("kite,cái diều; con diều\n", Mode.ADD);
        assertThat(result.errors()).isEmpty();
        assertThat(result.items().getLast()).extracting(Word::term, Word::meaning)
                .containsExactly("kite", "cái diều; con diều");
        assertThat(result.notes()).singleElement().asString()
                .startsWith("Đoán dấu ngăn cách là dấu phẩy").contains("sep=,");
        // Phẩy nằm trong cột đầu khi tách bằng chấm phẩy: vẫn là chấm phẩy, và cũng báo là đoán.
        assertThat(CsvText.guess("a;b,c\nd;e,f\n")).isEqualTo(new CsvText.Guess(';', true));
        assertThat(CsvText.guess("term,meaning\nkite,cái diều; con diều\n").tied()).isFalse();
    }

    @Test
    void aFirstRowOfOrdinaryWordsIsDataNotAHeader() {
        Result<Word> result = words("back,quay lại\nword,từ ngữ\n", Mode.ADD);
        assertThat(result.errors()).isEmpty();
        assertThat(result.count('+')).isEqualTo(2);
        // Tên tiếng Việt có dấu là tiêu đề.
        assertThat(words("Từ;Nghĩa\nkite;cái diều\n", Mode.ADD).count('+')).isEqualTo(1);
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
    void withoutAPassageColumnQuestionsMatchOnTheirTextAndKeepTheirPassage() {
        List<Question> withPassage = List.of(new Question(1, "Dear team, the meeting moved to Friday.",
                "When is the meeting?", List.of("Monday", "Tuesday", "Thursday", "Friday"), 3, null, null, null));
        Result<Question> result = CsvImport.questions(
                "question,option_a,option_b,option_c,option_d,correct,explanation\n"
                        + "When is the meeting?,Monday,Tuesday,Thursday,Friday,D,Đoạn văn nói thứ Sáu.\n",
                withPassage, Mode.REPLACE);
        assertThat(result.errors()).isEmpty();
        assertThat(result.count('-')).isZero();
        assertThat(result.items()).singleElement().satisfies(q -> {
            assertThat(q.passage()).isEqualTo("Dear team, the meeting moved to Friday.");
            assertThat(q.explanation()).isEqualTo("Đoạn văn nói thứ Sáu.");
        });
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
