package com.flowark.api.importing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.flowark.api.support.LogText;
import com.flowark.api.web.exception.BadRequestException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads CSV, XLSX, JSON and YAML uploads into uniform rows. Header names are normalised to lowercase
 * letters and digits so {@code Log Index}, {@code log_index} and {@code logIndex} all become {@code logindex}.
 */
@Slf4j
@Component
public class TabularReader {

    private static final long MAX_UNCOMPRESSED_ENTRY_BYTES = 50L * 1024 * 1024;
    private static final double MIN_INFLATE_RATIO = 0.01;

    static {
        // Uploads are capped at 5 MB, but an xlsx is a zip: bound what it may expand to (zip bombs).
        ZipSecureFile.setMaxEntrySize(MAX_UNCOMPRESSED_ENTRY_BYTES);
        ZipSecureFile.setMinInflateRatio(MIN_INFLATE_RATIO);
    }

    private final int maxRows;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final YAMLMapper yamlMapper = new YAMLMapper();
    private final CsvMapper csvMapper = new CsvMapper();

    public TabularReader(@Value("${flowark.import.max-rows:5000}") int maxRows) {
        this.maxRows = maxRows;
    }

    public List<ImportRow> read(String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new BadRequestException("The uploaded file is empty");
        }
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".csv")) {
                return read("csv", content, readCsv(content));
            }
            if (name.endsWith(".xlsx")) {
                return read("xlsx", content, readXlsx(content));
            }
            if (name.endsWith(".json")) {
                return read("json", content, readTree(jsonMapper.readTree(content)));
            }
            if (name.endsWith(".yaml") || name.endsWith(".yml")) {
                return read("yaml", content, readTree(yamlMapper.readTree(content)));
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BadRequestException bad) {
                throw bad;
            }
            log.debug("uploaded file could not be parsed as {}: {}", extension(name), e.getClass().getSimpleName());
            throw new BadRequestException("The file could not be parsed: " + rootMessage(e));
        }
        log.debug("uploaded file has an unsupported type ({})", extension(name));
        throw new BadRequestException("Unsupported file type; use .csv, .xlsx, .json, .yaml or .yml");
    }

    private static List<ImportRow> read(String format, byte[] content, List<ImportRow> rows) {
        log.debug("read {} bytes as {}: {} row(s)", content.length, format, rows.size());
        return rows;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "no extension" : LogText.safe(name.substring(dot));
    }

    public static String normalizeKey(String header) {
        return header == null ? "" : header.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private List<ImportRow> readCsv(byte[] content) throws IOException {
        CsvSchema schema = CsvSchema.emptySchema().withHeader();
        List<ImportRow> rows = new ArrayList<>();
        try (MappingIterator<Map<String, String>> it = csvMapper.readerFor(Map.class).with(schema)
                .readValues(new ByteArrayInputStream(content))) {
            while (it.hasNext()) {
                Map<String, String> raw = it.next();
                Map<String, String> values = new LinkedHashMap<>();
                raw.forEach((k, v) -> values.put(normalizeKey(k), blankToNull(v)));
                add(rows, values);
            }
        }
        return rows;
    }

    private List<ImportRow> readXlsx(byte[] content) throws IOException {
        List<ImportRow> rows = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            Sheet sheet = workbook.getSheetAt(0);
            Iterator<Row> it = sheet.iterator();
            if (!it.hasNext()) {
                return rows;
            }
            List<String> headers = new ArrayList<>();
            for (Cell cell : it.next()) {
                while (headers.size() < cell.getColumnIndex()) {
                    headers.add("");
                }
                headers.add(normalizeKey(formatter.formatCellValue(cell)));
            }
            while (it.hasNext()) {
                Row row = it.next();
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < headers.size(); i++) {
                    Cell cell = row.getCell(i);
                    values.put(headers.get(i), cell == null ? null : blankToNull(formatter.formatCellValue(cell)));
                }
                add(rows, values);
            }
        }
        return rows;
    }

    private List<ImportRow> readTree(JsonNode root) {
        JsonNode array = root;
        if (root != null && root.isObject()) {
            array = null;
            for (JsonNode child : root) {
                if (child.isArray()) {
                    array = child;
                    break;
                }
            }
        }
        if (array == null || !array.isArray()) {
            throw new BadRequestException("The file must contain a list of entries");
        }
        List<ImportRow> rows = new ArrayList<>();
        for (JsonNode item : array) {
            if (!item.isObject()) {
                throw new BadRequestException("Every entry in the list must be an object");
            }
            Map<String, String> values = new LinkedHashMap<>();
            item.fields().forEachRemaining(e -> values.put(normalizeKey(e.getKey()), text(e.getValue())));
            add(rows, values);
        }
        return rows;
    }

    private void add(List<ImportRow> rows, Map<String, String> values) {
        if (rows.size() >= maxRows) {
            throw new BadRequestException("The file has more than " + maxRows + " rows");
        }
        if (values.values().stream().allMatch(v -> v == null)) {
            return;
        }
        rows.add(new ImportRow(rows.size() + 1, values));
    }

    private static String text(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isArray()) {
            StringJoiner joiner = new StringJoiner(";");
            node.forEach(n -> joiner.add(n.asText()));
            return blankToNull(joiner.toString());
        }
        return blankToNull(node.asText());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null ? root.getClass().getSimpleName() : message.lines().findFirst().orElse("invalid content");
    }
}
