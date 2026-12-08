package com.learninge.server.content.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.UncheckedIOException;

import org.junit.jupiter.api.Test;

class ImportCommandTest {

    @Test
    void onlyContentValidationErrorsAreQuotedInTheAlert() {
        assertThat(ImportCommand.failed(new ContentImporter.Invalid("bộ T01: nội dung đã đổi nhưng version chưa tăng")))
                .contains("version chưa tăng");
        String other = ImportCommand.failed(
                new IllegalStateException("mongodb://content:mat-khau@mongo:27017 không trả lời"));
        assertThat(other).contains("IllegalStateException").doesNotContain("mongodb", "mat-khau");
        assertThat(ImportCommand.failed(new UncheckedIOException(new java.io.IOException("/content-data/x"))))
                .doesNotContain("/content-data");
    }
}
