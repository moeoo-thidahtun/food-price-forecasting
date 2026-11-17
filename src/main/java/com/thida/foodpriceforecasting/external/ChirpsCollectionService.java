package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.config.ExternalSourceProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.thida.foodpriceforecasting.common.ChirpsCsvColumn.*;

@Service
public class ChirpsCollectionService implements ExternalSource{
    private static final LocalDate START = LocalDate.of(2008, 1, 1);
    private static final Set<Integer> DEKADS = Set.of(1, 11, 21);

    private final ExternalHdx hdx;
    private final ExternalSourceProperties properties;

    ChirpsCollectionService(ExternalHdx hdx, ExternalSourceProperties properties) {
        this.hdx = hdx;
        this.properties = properties;
    }

    @Override
    public Id id() {
        return Id.CHIRPS;
    }

    @Override
    public Release discover() throws Exception {
        var source = properties.getChirps();
        return hdx.discover(source.getDatasetId(), source.getResourceId(), "CSV");
    }

    @Override
    public InputStream open(Release release) throws Exception {
        return hdx.open(release);
    }

    @Override
    public List<Object[]> parse(Path archive, Release release) throws IOException {
        try (Reader reader = Files.newBufferedReader(archive)) {
            return read(reader);
        }
    }

    static List<Object[]> read(Reader reader) throws IOException {
        List<Object[]> observations = new ArrayList<>();
        Set<List<?>> keys = new HashSet<>();

        try (var csv = ExternalSource.csv(reader, DATE.getColumnName(),
                ADM_LEVEL.getColumnName(), PCODE.getColumnName(), RFH.getColumnName())) {
            for (var row : csv) {
                if (!"1".equals(row.get(ADM_LEVEL.getColumnName()))) {
                    continue;
                }

                LocalDate date = LocalDate.parse(row.get(DATE.getColumnName()));
                if (date.isBefore(START)) {
                    continue;
                }

                String pcode = row.get(PCODE.getColumnName());
                if (pcode.isBlank() || !DEKADS.contains(date.getDayOfMonth())) {
                    throw new IllegalArgumentException(
                            "Invalid CHIRPS PCODE or dekad at row " + row.getRecordNumber());
                }
                if (!keys.add(List.of(pcode, date))) {
                    throw new IllegalArgumentException("Duplicate CHIRPS PCODE/dekad: " + pcode + " " + date);
                }

                String version = row.isMapped(VERSION.getColumnName())
                        ? row.get(VERSION.getColumnName()) : "";

                observations.add(new Object[]{
                        null, date, nonnegative(row.get(RFH.getColumnName())),
                        version.isBlank() ? null : version, pcode
                });
            }
        }
        return observations;
    }

    static BigDecimal nonnegative(String value) {
        try {
            BigDecimal number = new BigDecimal(value);
            return number.signum() < 0 ? null : number;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
