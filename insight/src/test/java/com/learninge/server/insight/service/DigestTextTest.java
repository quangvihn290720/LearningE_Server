package com.learninge.server.insight.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.bson.Document;
import org.junit.jupiter.api.Test;

class DigestTextTest {

    @Test
    void listsEveryCountOfTheDay() {
        Document day = new Document("_id", "2026-12-06").append("new_users", 12).append("deleted_users", 1)
                .append("dau", 30).append("cards_reviewed", 1234).append("quiz_count", 56).append("exam_count", 3)
                .append("xp_total", 4560L).append("login_failed", 7).append("locks", 0);
        assertThat(DigestCommand.text(LocalDate.parse("2026-12-06"), day, 2)).isEqualTo("""
                Bản tin ngày 06/12/2026
                Tài khoản: +12 mới, 1 đã xóa
                Người học hoạt động: 30
                Thẻ đã ôn: 1234, quiz: 56, đề thi: 3
                XP: 4560
                Sai mật khẩu: 7, bị khóa: 0
                Lỗi máy chủ (lời gọi từ app): 2""");
    }

    @Test
    void emptyDayShowsZeros() {
        String text = DigestCommand.text(LocalDate.parse("2026-12-06"), new Document(), 0);
        assertThat(text).contains("Tài khoản: +0 mới, 0 đã xóa", "Người học hoạt động: 0", "XP: 0");
    }
}
