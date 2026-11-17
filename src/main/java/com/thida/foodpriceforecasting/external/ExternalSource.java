package com.thida.foodpriceforecasting.external;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackReader;
import java.io.Reader;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

public interface ExternalSource {
    enum Id {
        ACLED(59701), CHIRPS(59702), RTFX(59703);

        final int databaseLock;

        Id(int databaseLock) {
            this.databaseLock = databaseLock;
        }
    }

    record Release(
            String datasetId, String resourceId, String filename,
            LocalDate date, String revision, URI download
    ) {}

    Id id();

    Release discover() throws Exception;

    InputStream open(Release release) throws Exception;

    List<Object[]> parse(Path archive, Release release) throws Exception;

    static CSVParser csv(Reader reader, String... headers) throws IOException {
        var input = new PushbackReader(reader, 1);
        int first = input.read();
        if (first != -1 && first != 0xfeff) {
            input.unread(first);
        }

        CSVParser parser = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setTrim(true)
                .setIgnoreEmptyLines(true)
                .get()
                .parse(input);

        for (String header : headers) {
            if (!parser.getHeaderMap().containsKey(header)) {
                parser.close();
                throw new IOException("Missing CSV header: " + header);
            }
        }
        return parser;
    }
}
