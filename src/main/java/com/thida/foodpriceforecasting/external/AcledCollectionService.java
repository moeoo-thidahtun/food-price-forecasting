package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.common.AcledExcelColumn;
import com.thida.foodpriceforecasting.config.ExternalSourceProperties;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;

import static com.thida.foodpriceforecasting.common.AcledExcelColumn.*;

@Service
public class AcledCollectionService implements ExternalSource{
    private static final DateTimeFormatter MONTH_FORMAT = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("MMMM uuuu")
            .toFormatter(Locale.ENGLISH);

    private final ExternalHdx hdx;
    private final ExternalSourceProperties properties;

    AcledCollectionService(ExternalHdx hdx, ExternalSourceProperties properties) {
        this.hdx = hdx;
        this.properties = properties;
    }

    @Override
    public Id id() {
        return Id.ACLED;
    }

    @Override
    public Release discover() throws Exception {
        var source = properties.getAcled();
        return hdx.discover(source.getDatasetId(), source.getResourceId(), "XLSX");
    }

    @Override
    public InputStream open(Release release) throws Exception {
        return hdx.open(release);
    }

    @Override
    public List<Object[]> parse(Path archive, Release release) throws Exception {
        try (Workbook workbook = WorkbookFactory.create(archive.toFile(), null, true)) {
            return read(workbook);
        }
    }

    static List<Object[]> read(Workbook workbook) {
        var formatter = new DataFormatter(Locale.ROOT);
        Sheet sheet = null;
        Map<AcledExcelColumn, Integer> columns = Map.of();

        for (Sheet candidate : workbook) {
            Row header = candidate.getRow(candidate.getFirstRowNum());
            if (header == null) {
                continue;
            }

            Map<AcledExcelColumn, Integer> found = findColumns(header, formatter);
            if (found.size() == AcledExcelColumn.values().length) {
                if (sheet != null) {
                    throw new IllegalArgumentException("Multiple ACLED observation sheets");
                }
                sheet = candidate;
                columns = found;
            }
        }

        if (sheet == null) {
            throw new IllegalArgumentException("ACLED observation sheet not found");
        }

        List<Object[]> observations = new ArrayList<>();
        Set<List<?>> keys = new HashSet<>();

        for (Row row : sheet) {
            if (row.getRowNum() == sheet.getFirstRowNum()) {
                continue;
            }

            String iso = value(row, columns, formatter, ISO3);
            if (iso.isBlank() && isBlank(row, columns, formatter)) {
                continue;
            }
            if (!"MMR".equals(iso)) {
                throw new IllegalArgumentException(
                        "Unexpected ACLED " + ISO3.getColumnName() + " on row "
                                + (row.getRowNum() + 1));
            }

            String admin1Code = required(row, columns, formatter, ADMIN1_PCODE);
            String admin2Code = required(row, columns, formatter, ADMIN2_PCODE);
            LocalDate month = YearMonth.parse(
                    required(row, columns, formatter, MONTH) + " "
                            + required(row, columns, formatter, YEAR), MONTH_FORMAT).atDay(1);

            if (!keys.add(List.of(admin2Code, month))) {
                throw new IllegalArgumentException(
                        "Duplicate ACLED district-month: " + admin2Code + " " + month);
            }

            observations.add(new Object[]{
                    null, admin1Code, required(row, columns, formatter, ADMIN1),
                    admin2Code, required(row, columns, formatter, ADMIN2), month,
                    count(row, columns, formatter, EVENTS),
                    count(row, columns, formatter, FATALITIES)
            });
        }
        return observations;
    }

    private static Map<AcledExcelColumn, Integer> findColumns(Row header, DataFormatter formatter) {
        Map<String, Integer> indicesByName = new HashMap<>();
        for (Cell cell : header) {
            indicesByName.put(formatter.formatCellValue(cell).trim(), cell.getColumnIndex());
        }

        Map<AcledExcelColumn, Integer> columns = new EnumMap<>(AcledExcelColumn.class);
        for (AcledExcelColumn column : AcledExcelColumn.values()) {
            Integer index = indicesByName.get(column.getColumnName());
            if (index != null) {
                columns.put(column, index);
            }
        }
        return columns;
    }

    private static boolean isBlank(
            Row row, Map<AcledExcelColumn, Integer> columns, DataFormatter formatter
    ) {
        return Arrays.stream(AcledExcelColumn.values())
                .allMatch(column -> value(row, columns, formatter, column).isBlank());
    }

    private static String value(
            Row row, Map<AcledExcelColumn, Integer> columns, DataFormatter formatter,
            AcledExcelColumn column
    ) {
        return formatter.formatCellValue(row.getCell(columns.get(column))).trim();
    }

    private static String required(
            Row row, Map<AcledExcelColumn, Integer> columns, DataFormatter formatter,
            AcledExcelColumn column
    ) {
        String value = value(row, columns, formatter, column);
        if (value.isBlank()) {
            throw new IllegalArgumentException(
                    "Missing ACLED " + column.getColumnName() + " on row " + (row.getRowNum() + 1));
        }
        return value;
    }

    private static long count(
            Row row, Map<AcledExcelColumn, Integer> columns, DataFormatter formatter,
            AcledExcelColumn column
    ) {
        Cell cell = row.getCell(columns.get(column));
        long number = cell != null && cell.getCellType() == CellType.NUMERIC
                ? BigDecimal.valueOf(cell.getNumericCellValue()).longValueExact()
                : new BigDecimal(required(row, columns, formatter, column)).longValueExact();

        if (number < 0) {
            throw new IllegalArgumentException(
                    "Negative ACLED " + column.getColumnName() + " on row " + (row.getRowNum() + 1));
        }
        return number;
    }
}
