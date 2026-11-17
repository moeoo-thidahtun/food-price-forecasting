package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.common.RtfxCsvColumn;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipFile;

import static com.thida.foodpriceforecasting.common.RtfxCsvColumn.*;

@Service
public class RtfxCollectionService implements ExternalSource{
    private static final String[] REQUIRED_HEADERS = Arrays.stream(RtfxCsvColumn.values())
            .map(RtfxCsvColumn::getColumnName)
            .toArray(String[]::new);

    private final WorldBankClient client;
    private final ExternalArchive archiveStorage;

    RtfxCollectionService(WorldBankClient client, ExternalArchive archiveStorage) {
        this.client = client;
        this.archiveStorage = archiveStorage;
    }

    @Override
    public Id id() {
        return Id.RTFX;
    }

    @Override
    public Release discover() {
        return client.latest();
    }

    @Override
    public InputStream open(Release release) throws Exception {
        return client.open(release);
    }

    @Override
    public List<Object[]> parse(Path archive, Release release) throws IOException {
        String csvName = release.filename().replaceFirst("\\.zip$", ".csv");

        try (var zip = new ZipFile(archive.toFile())) {
            var matches = zip.stream()
                    .filter(entry -> !entry.isDirectory() && csvName.equals(entry.getName()))
                    .toList();
            if (matches.size() != 1) {
                throw new IOException("Expected one " + csvName + " in the RTFX ZIP");
            }

            var entry = matches.getFirst();
            try (var data = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
                var extracted = archiveStorage.saveIn(archive.getParent(), csvName, data);
                if (data.getChecksum().getValue() != entry.getCrc()) {
                    throw new IOException("RTFX CSV failed the ZIP CRC check");
                }
                Path csvPath = Path.of(URI.create(extracted.storageLocation()));
                try (Reader reader = Files.newBufferedReader(csvPath)) {
                    return read(reader);
                }
            }
        }
    }

    static List<Object[]> read(Reader reader) throws IOException {
        List<Object[]> observations = new ArrayList<>();
        Set<List<?>> keys = new HashSet<>();

        try (var csv = ExternalSource.csv(reader, REQUIRED_HEADERS)) {
            for (var row : csv) {
                String market = row.get(MARKET_NAME.getColumnName());
                if ("Market Average".equalsIgnoreCase(market)) {
                    continue;
                }

                if (!"MMR".equals(row.get(ISO3.getColumnName()))
                        || !"MMK".equals(row.get(CURRENCY.getColumnName()))) {
                    throw new IllegalArgumentException(
                            "Expected Myanmar RTFX in MMK at row " + row.getRecordNumber());
                }

                LocalDate date = LocalDate.parse(row.get(PRICE_DATE.getColumnName()));
                if (date.getDayOfMonth() != 1) {
                    throw new IllegalArgumentException(
                            "Expected a first-of-month RTFX date at row " + row.getRecordNumber());
                }

                var rate = ChirpsCollectionService.nonnegative(
                        row.get(EXCHANGE_RATE_UNOFFICIAL.getColumnName()));
                if (rate == null || rate.signum() == 0) {
                    continue;
                }

                String geoId = row.get(GEO_ID.getColumnName());
                if (geoId.isBlank() || market.isBlank()) {
                    throw new IllegalArgumentException(
                            "Missing RTFX market identity at row " + row.getRecordNumber());
                }
                if (!keys.add(List.of(geoId, date))) {
                    throw new IllegalArgumentException("Duplicate RTFX market/date: " + geoId + " " + date);
                }

                observations.add(new Object[]{
                        null, geoId, row.get(ADM1_NAME.getColumnName()),
                        row.get(ADM2_NAME.getColumnName()), market, date, rate
                });
            }
        }
        return observations;
    }
}
