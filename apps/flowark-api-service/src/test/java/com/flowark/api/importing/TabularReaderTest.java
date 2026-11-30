package com.flowark.api.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowark.api.web.exception.BadRequestException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class TabularReaderTest {

    private final TabularReader reader = new TabularReader(5);

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void shouldReadCsvWithNormalisedHeaders() {
        List<ImportRow> rows = reader.read("systems.csv", bytes("Name,Log Index,log_index2\nApi,main,x\n,,\nDb,,y\n"));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("name")).isEqualTo("Api");
        assertThat(rows.get(0).get("logindex")).isEqualTo("main");
        assertThat(rows.get(1).get("logindex")).isNull();
        assertThat(rows.get(1).number()).isEqualTo(2);
    }

    @Test
    void shouldReadJsonArrayAndJoinListValues() {
        List<ImportRow> rows = reader.read("s.json", bytes("[{\"name\":\"Api\",\"environments\":[\"dev\",\"prod\"]}]"));
        assertThat(rows.get(0).get("environments")).isEqualTo("dev;prod");
    }

    @Test
    void shouldReadYamlListUnderAKey() {
        List<ImportRow> rows = reader.read("links.yaml", bytes("links:\n  - name: Board\n    url: https://g.example.com\n"));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("url")).isEqualTo("https://g.example.com");
    }

    @Test
    void shouldReadXlsx() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet();
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("Name");
            header.createCell(1).setCellValue("Team");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("Api");
            row.createCell(1).setCellValue(42);
            workbook.write(out);
        }
        List<ImportRow> rows = reader.read("s.xlsx", out.toByteArray());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("name")).isEqualTo("Api");
        assertThat(rows.get(0).get("team")).isEqualTo("42");
    }

    @Test
    void shouldRejectUnsupportedEmptyAndMalformedFiles() {
        assertThatThrownBy(() -> reader.read("s.txt", bytes("x"))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> reader.read("s.csv", new byte[0])).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> reader.read("s.json", bytes("{not json"))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> reader.read("s.json", bytes("{\"a\":1}"))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> reader.read("s.json", bytes("[1,2]"))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> reader.read("s.xlsx", bytes("not a zip"))).isInstanceOf(BadRequestException.class);
    }

    @Test
    void shouldRejectFilesOverTheRowLimit() {
        String csv = "name\na\nb\nc\nd\ne\nf\n";
        assertThatThrownBy(() -> reader.read("s.csv", bytes(csv)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("more than 5 rows");
    }
}
