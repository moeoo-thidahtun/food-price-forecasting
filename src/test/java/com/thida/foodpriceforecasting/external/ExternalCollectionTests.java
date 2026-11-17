package com.thida.foodpriceforecasting.external;

import com.thida.foodpriceforecasting.config.ExternalSourceProperties;
import com.thida.foodpriceforecasting.dto.StoredRawFile;
import com.thida.foodpriceforecasting.entity.ExternalImportHistory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class ExternalCollectionTests {
    private static final String RTFX_HEADER =
            "ISO3,geo_id,adm1_name,adm2_name,mkt_name,price_date,currency,exchange_rate_unofficial\n";

    @Test
    void hdxCollectorsUseTheirOwnConfiguredIds() throws Exception {
        var properties = new ExternalSourceProperties();
        properties.getAcled().setDatasetId("configured-acled-dataset");
        properties.getAcled().setResourceId("configured-acled-resource");
        properties.getChirps().setDatasetId("configured-chirps-dataset");
        properties.getChirps().setResourceId("configured-chirps-resource");
        var hdx = mock(ExternalHdx.class);

        new AcledCollectionService(hdx, properties).discover();
        new ChirpsCollectionService(hdx, properties).discover();

        verify(hdx).discover("configured-acled-dataset", "configured-acled-resource", "XLSX");
        verify(hdx).discover("configured-chirps-dataset", "configured-chirps-resource", "CSV");
    }

    @Test
    void acledFindsDataSheetAndPreservesDistrictIdentity() throws Exception {
        try (var book = new XSSFWorkbook()) {
            book.createSheet("License").createRow(0).createCell(0).setCellValue("Licensing");
            var sheet = book.createSheet("District data");

            String[] headers = {"ISO3", "Admin1", "Admin1 Pcode", "Admin2",
                    "Admin2 Pcode", "Month", "Year", "Events", "Fatalities"};
            String[] values = {"MMR", "Shan-North", "MMR015", "District",
                    "MMR015001", "February", "2021", "10", "5"};

            var header = sheet.createRow(0);
            var row = sheet.createRow(1);
            for (int column = 0; column < headers.length; column++) {
                header.createCell(column).setCellValue(headers[column]);
                row.createCell(column).setCellValue(values[column]);
            }

            assertArrayEquals(new Object[]{null, "MMR015", "Shan-North", "MMR015001",
                            "District", LocalDate.of(2021, 2, 1), 10L, 5L},
                    AcledCollectionService.read(book).getFirst());

            var duplicate = sheet.createRow(2);
            for (int column = 0; column < values.length; column++) {
                duplicate.createCell(column).setCellValue(values[column]);
            }

            assertThrows(IllegalArgumentException.class, () -> AcledCollectionService.read(book));
        }
    }

    @Test
    void chirpsAppliesCutoffAndAdminLevelAndPreservesMissingDekad() throws Exception {
        var rows = ChirpsCollectionService.read(new StringReader("""
            date,adm_level,PCODE,rfh,r1h,version
            2007-12-21,1,MMR013,9,99,final
            2008-01-01,2,MMR013001,9,99,final
            2008-01-01,1,MMR013,1.25,99,final
            2008-01-11,1,MMR013,,99,preliminary
            2008-01-21,1,MMR013,0,99,final
            """));

        assertEquals(3, rows.size());
        assertEquals(new BigDecimal("1.25"), rows.get(0)[2]);
        assertNull(rows.get(1)[2]);
        assertEquals("preliminary", rows.get(1)[3]);
        assertEquals(BigDecimal.ZERO, rows.get(2)[2]);
    }

    @Test
    void rtfxExcludesNationalRowsAndRejectsDuplicateMarketDate() throws Exception {
        String market = "MMR,gid_1,Yangon,East,88 ward,2026-11-01,MMK,2127.06\n";
        String national = "MMR,summary,,,Market Average,2026-11-01,MMK,3000\n";

        var rows = RtfxCollectionService.read(new StringReader(RTFX_HEADER + national + market));
        assertEquals(1, rows.size());
        assertEquals("gid_1", rows.getFirst()[1]);
        assertEquals(LocalDate.of(2026, 11, 1), rows.getFirst()[5]);
        assertEquals(new BigDecimal("2127.06"), rows.getFirst()[6]);
        assertThrows(IllegalArgumentException.class,
                () -> RtfxCollectionService.read(new StringReader(RTFX_HEADER + market + market)));
    }

    @Test
    void rtfxRejectsUnexpectedCurrency() {
        String market = "MMR,gid_1,Yangon,East,88 ward,2026-11-01,USD,2127.06\n";
        assertThrows(IllegalArgumentException.class,
                () -> RtfxCollectionService.read(new StringReader(RTFX_HEADER + market)));
    }

    @Test
    void rtfxRejectsMidMonthDate() {
        String market = "MMR,gid_1,Yangon,East,88 ward,2026-11-15,MMK,2127.06\n";
        assertThrows(IllegalArgumentException.class,
                () -> RtfxCollectionService.read(new StringReader(RTFX_HEADER + market)));
    }

    @Test
    void worldBankUsesConfiguredDatasetAndNewestCompatibleRelease() {
        var link = new WorldBankClient.Links(
                "https://microdata.worldbank.org/api/downloads/download/example");
        var listing = new WorldBankClient.Listing("success", List.of(
                new WorldBankClient.FileEntry(81, "MMR_RTFX_mkt_2007_2026-11-02.zip",
                        "2026-11-02", "2026-11-05T13:30:04-05:00", link),
                new WorldBankClient.FileEntry(90, "MMR_RTP_details_mkt_2007_2026-11-09.zip",
                        "2026-11-09", null, link),
                new WorldBankClient.FileEntry(80, "MMR_RTFX_mkt_2007_2026-10-05.zip",
                        "2026-10-05", null, link)));

        var selected = WorldBankClient.select("configured-rtfx-dataset", listing);
        assertEquals("configured-rtfx-dataset", selected.datasetId());
        assertEquals("81", selected.resourceId());
        assertEquals(LocalDate.of(2026, 11, 2), selected.date());
        assertEquals(URI.create(link.download()), selected.download());
    }

    @Test
    void newlyDownloadedRtfxZipMustPassValidationEvenWhenChecksumMatches() throws Exception {
        var store = mock(ExternalImportStore.class);
        var archive = mock(ExternalArchive.class);
        var rtfx = mock(ExternalSource.class);
        var source = ExternalSource.Id.RTFX;

        var previous = new ExternalImportHistory();
        previous.setId(1L);
        previous.setReleaseDate(LocalDate.of(2026, 11, 2));
        previous.setSourceRevision("81|2026-11-05T18:30:04Z");
        previous.setSha256("matching-checksum");

        var release = new ExternalSource.Release(
                "MMR_2023_RTFX_v01_M", "82", "MMR_RTFX_mkt_2007_2026-11-09.zip",
                LocalDate.of(2026, 11, 9), "82|2026-11-09T18:30:00Z",
                URI.create("https://microdata.worldbank.org/api/downloads/download/example"));

        Path archivePath = Path.of(release.filename()).toAbsolutePath();
        var stored = new StoredRawFile(archivePath.toUri().toString(), 1, previous.getSha256());
        var validationFailure = new IOException("Expected CSV missing from RTFX ZIP");

        when(rtfx.id()).thenReturn(source);
        when(store.latest(source)).thenReturn(Optional.of(previous));
        when(rtfx.discover()).thenReturn(release);
        when(rtfx.open(release)).thenReturn(new ByteArrayInputStream(new byte[]{1}));
        when(archive.save(eq(source), any(), eq(release.filename()), any())).thenReturn(stored);
        when(rtfx.parse(archivePath, release)).thenThrow(validationFailure);

        new ExternalCollectionRunner(archive, store).collect(rtfx);

        verify(rtfx).parse(archivePath, release);
        verify(store, never()).commit(any(), any(), any(), any(), any(), any(), any());
        verify(store).failure(eq(source), any(), any(), eq(release), eq(stored), eq(validationFailure));
    }

    @Test
    void failedAcledRunDoesNotPreventIndependentChirpsPoll() throws Exception {
        var store = mock(ExternalImportStore.class);
        var archive = mock(ExternalArchive.class);
        var acled = mock(ExternalSource.class);
        var chirps = mock(ExternalSource.class);

        when(acled.id()).thenReturn(ExternalSource.Id.ACLED);
        when(chirps.id()).thenReturn(ExternalSource.Id.CHIRPS);
        when(store.latest(ExternalSource.Id.ACLED)).thenReturn(Optional.empty());
        when(acled.discover()).thenThrow(new IOException("HDX unavailable"));

        var release = new ExternalSource.Release("dataset", "resource", "rain.csv",
                null, "same-revision", URI.create("https://example.org/rain.csv"));
        var previous = new ExternalImportHistory();
        previous.setDatasetId(release.datasetId());
        previous.setResourceId(release.resourceId());
        previous.setFilename(release.filename());
        previous.setSourceRevision(release.revision());

        when(store.latest(ExternalSource.Id.CHIRPS)).thenReturn(Optional.of(previous));
        when(chirps.discover()).thenReturn(release);

        var runner = new ExternalCollectionRunner(archive, store);
        assertDoesNotThrow(() -> runner.collect(acled));
        assertDoesNotThrow(() -> runner.collect(chirps));

        verify(store).failure(eq(ExternalSource.Id.ACLED), any(), any(),
                isNull(), isNull(), any(IOException.class));
        verify(chirps).discover();
        verify(chirps, never()).open(any());
        verifyNoInteractions(archive);
    }
}
