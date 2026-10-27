package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.MarketCsvColumn;
import com.thida.foodpriceforecasting.common.PriceCsvColumn;
import com.thida.foodpriceforecasting.common.WfpFoodCategory;
import com.thida.foodpriceforecasting.dto.WfpCsvImportResult;
import com.thida.foodpriceforecasting.entity.*;
import com.thida.foodpriceforecasting.repository.*;
import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CsvImportService {
    private static final Logger log =
            LoggerFactory.getLogger(CsvImportService.class);

    private final RegionRepository regions;
    private final MarketRepository markets;
    private final FoodRepository foods;
    private final WfpFoodPriceRepository prices;

    private CSVParser open(Path path, String... required)
            throws IOException {

        CSVParser parser = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .get()
                .parse(Files.newBufferedReader(
                        path,
                        StandardCharsets.UTF_8));

        for (String column : required) {
            if (!parser.getHeaderMap().containsKey(column)) {
                parser.close();

                throw new IllegalArgumentException(
                        "Missing CSV column '"
                                + column
                                + "' in "
                                + path.getFileName());
            }
        }

        return parser;
    }

    private String required(CSVRecord row, String column) {
        String value = row.get(column);

        if (value.isBlank()) {
            throw new IllegalArgumentException(
                    "Blank "
                            + column
                            + " at CSV row "
                            + row.getRecordNumber());
        }

        return value;
    }

    private Region region(
            String name,
            Map<String, Region> cache
    ) {

        return cache.computeIfAbsent(name, key -> {
            Region region = new Region();
            region.setRegionName(key);
            return regions.save(region);
        });
    }

    private String key(WfpFoodPrice price) {
        return price.getMarket().getMarketId()
                + "|" + price.getFood().getFoodId()
                + "|" + price.getObservationDate()
                + "|" + price.getUnit()
                + "|" + price.getCurrency()
                + "|" + price.getPriceType()
                + "|" + price.getPriceFlag();
    }

    @Transactional(rollbackFor = IOException.class)
    public int importFiles(
            Path marketFile,
            Path priceFile
    ) throws IOException {

        return importFilesInternal(
                marketFile,
                priceFile).newObservations();
    }

    @Transactional(rollbackFor = IOException.class)
    public WfpCsvImportResult importFilesWithResult(
            Path marketFile,
            Path priceFile
    ) throws IOException {

        return importFilesInternal(marketFile, priceFile);
    }

    private WfpCsvImportResult importFilesInternal(
            Path marketFile,
            Path priceFile
    ) throws IOException {

        Map<String, Region> regionCache = loadRegions();
        Map<Long, Market> marketCache = loadMarkets();
        Map<Long, Food> foodCache = loadFoods();

        Map<String, WfpFoodPrice> observations =
                loadObservations();

        importMarketsInternal(
                marketFile,
                regionCache,
                marketCache);

        return importPricesInternal(
                priceFile,
                marketCache,
                foodCache,
                observations);
    }

    @Transactional(rollbackFor = IOException.class)
    public void importMarkets(Path marketFile)
            throws IOException {

        importMarketsInternal(
                marketFile,
                loadRegions(),
                loadMarkets());

        log.info("Market CSV import complete");
    }

    @Transactional(rollbackFor = IOException.class)
    public int importPrices(Path priceFile)
            throws IOException {

        return importPricesInternal(
                priceFile,
                loadMarkets(),
                loadFoods(),
                loadObservations()).newObservations();
    }

    @Transactional(rollbackFor = IOException.class)
    public WfpCsvImportResult importPricesWithResult(
            Path priceFile
    ) throws IOException {

        return importPricesInternal(
                priceFile,
                loadMarkets(),
                loadFoods(),
                loadObservations());
    }

    private Map<String, Region> loadRegions() {
        Map<String, Region> cache = new HashMap<>();

        regions.findAll().forEach(region ->
                cache.put(region.getRegionName(), region));

        return cache;
    }

    private Map<Long, Market> loadMarkets() {
        Map<Long, Market> cache = new HashMap<>();

        markets.findAll().forEach(market ->
                cache.put(market.getMarketId(), market));

        return cache;
    }

    private Map<Long, Food> loadFoods() {
        Map<Long, Food> cache = new HashMap<>();

        foods.findAll().forEach(food ->
                cache.put(food.getFoodId(), food));

        return cache;
    }

    private Map<String, WfpFoodPrice> loadObservations() {
        Map<String, WfpFoodPrice> observations = new HashMap<>();

        prices.findAll().forEach(price ->
                observations.put(key(price), price));

        return observations;
    }

    private void importMarketsInternal(
            Path marketFile,
            Map<String, Region> regionCache,
            Map<Long, Market> marketCache
    ) throws IOException {

        try (CSVParser csv = open(
                marketFile,
                MarketCsvColumn.MARKET_ID.getColumnName(),
                MarketCsvColumn.MARKET.getColumnName(),
                MarketCsvColumn.ADMIN1.getColumnName(),
                MarketCsvColumn.ADMIN2.getColumnName(),
                MarketCsvColumn.LATITUDE.getColumnName(),
                MarketCsvColumn.LONGITUDE.getColumnName())) {

            for (CSVRecord row : csv) {
                if (row.get(
                                MarketCsvColumn.MARKET_ID.getColumnName())
                        .startsWith("#")) {
                    continue;
                }

                Long id = Long.valueOf(required(
                        row,
                        MarketCsvColumn.MARKET_ID.getColumnName()));

                Region region = region(
                        required(
                                row,
                                MarketCsvColumn.ADMIN1.getColumnName()),
                        regionCache);

                Market market = marketCache.get(id);

                if (market == null) {
                    market = new Market();
                    market.setMarketId(id);
                }

                if (market.getRegion() != null
                        && !market.getRegion().getRegionId()
                        .equals(region.getRegionId())) {
                    throw new IllegalArgumentException(
                            "Conflicting admin1 for market " + id);
                }

                market.setRegion(region);

                market.setMarketName(required(
                        row,
                        MarketCsvColumn.MARKET.getColumnName()));

                market.setAdmin2(row.get(
                        MarketCsvColumn.ADMIN2.getColumnName()));

                String latitude = row.get(
                        MarketCsvColumn.LATITUDE.getColumnName());

                String longitude = row.get(
                        MarketCsvColumn.LONGITUDE.getColumnName());

                market.setLatitude(
                        latitude.isBlank()
                                ? null
                                : Double.valueOf(latitude));

                market.setLongitude(
                        longitude.isBlank()
                                ? null
                                : Double.valueOf(longitude));

                marketCache.put(id, markets.save(market));
            }
        }
    }

    private WfpCsvImportResult importPricesInternal(
            Path priceFile,
            Map<Long, Market> marketCache,
            Map<Long, Food> foodCache,
            Map<String, WfpFoodPrice> observations
    ) throws IOException {

        int newCount = 0;

        Set<String> existingKeys =
                new HashSet<>(observations.keySet());

        Set<String> updatedKeys = new HashSet<>();

        try (CSVParser csv = open(
                priceFile,
                PriceCsvColumn.DATE.getColumnName(),
                PriceCsvColumn.ADMIN1.getColumnName(),
                PriceCsvColumn.MARKET_ID.getColumnName(),
                PriceCsvColumn.COMMODITY.getColumnName(),
                PriceCsvColumn.COMMODITY_ID.getColumnName(),
                PriceCsvColumn.CATEGORY.getColumnName(),
                PriceCsvColumn.UNIT.getColumnName(),
                PriceCsvColumn.PRICE_FLAG.getColumnName(),
                PriceCsvColumn.PRICE_TYPE.getColumnName(),
                PriceCsvColumn.CURRENCY.getColumnName(),
                PriceCsvColumn.PRICE.getColumnName())) {

            for (CSVRecord row : csv) {
                String commodity = row.get(
                        PriceCsvColumn.COMMODITY.getColumnName());

                if (!WfpFoodCategory.containsCommodity(commodity)) {
                    continue;
                }

                if (!Constants.ACCEPTED_PRICE_FLAG.equals(
                        row.get(
                                PriceCsvColumn.PRICE_FLAG.getColumnName()))
                        || !Constants.ACCEPTED_PRICE_TYPE.equals(
                        row.get(
                                PriceCsvColumn.PRICE_TYPE.getColumnName()))
                        || !Constants.ACCEPTED_CURRENCY.equals(
                        row.get(
                                PriceCsvColumn.CURRENCY.getColumnName()))) {

                    throw new IllegalArgumentException(
                            "Unsupported price basis at CSV row "
                                    + row.getRecordNumber());
                }

                Long marketId = Long.valueOf(required(
                        row,
                        PriceCsvColumn.MARKET_ID.getColumnName()));

                Market market = marketCache.get(marketId);

                if (market == null) {
                    throw new IllegalArgumentException(
                            "Unknown market at CSV row "
                                    + row.getRecordNumber());
                }

                if (!market.getRegion().getRegionName().equals(
                        required(
                                row,
                                PriceCsvColumn.ADMIN1.getColumnName()))) {

                    throw new IllegalArgumentException(
                            "Market/admin1 mismatch at CSV row "
                                    + row.getRecordNumber());
                }

                Long foodId = Long.valueOf(required(
                        row,
                        PriceCsvColumn.COMMODITY_ID.getColumnName()));

                Food food = foodCache.get(foodId);

                if (food == null) {
                    food = new Food();
                    food.setFoodId(foodId);

                    food.setFoodName(required(
                            row,
                            PriceCsvColumn.COMMODITY.getColumnName()));

                    food.setFoodCategory(
                            WfpFoodCategory.getCategory(commodity));

                    food = foods.save(food);
                    foodCache.put(foodId, food);

                } else if (!food.getFoodName().equals(commodity)) {
                    throw new IllegalArgumentException(
                            "Conflicting commodity ID " + foodId);

                } else {
                    food.setFoodCategory(
                            WfpFoodCategory.getCategory(commodity));
                }

                WfpFoodPrice incoming = new WfpFoodPrice();

                incoming.setMarket(market);
                incoming.setFood(food);

                incoming.setObservationDate(LocalDate.parse(required(
                        row,
                        PriceCsvColumn.DATE.getColumnName())));

                incoming.setUnit(required(
                        row,
                        PriceCsvColumn.UNIT.getColumnName()));

                incoming.setCurrency(row.get(
                        PriceCsvColumn.CURRENCY.getColumnName()));

                incoming.setPriceType(row.get(
                        PriceCsvColumn.PRICE_TYPE.getColumnName()));

                incoming.setPriceFlag(row.get(
                        PriceCsvColumn.PRICE_FLAG.getColumnName()));

                incoming.setPrice(new BigDecimal(required(
                        row,
                        PriceCsvColumn.PRICE.getColumnName())));

                if (incoming.getPrice().signum() < 0
                        || incoming.getPrice().scale() > 6
                        || incoming.getPrice().precision()
                        - incoming.getPrice().scale() > 13) {

                    throw new IllegalArgumentException(
                            "Invalid price at CSV row "
                                    + row.getRecordNumber());
                }

                String observationKey = key(incoming);

                WfpFoodPrice existing =
                        observations.get(observationKey);

                if (existing == null) {
                    WfpFoodPrice saved = prices.save(incoming);
                    observations.put(observationKey, saved);
                    newCount++;

                } else if (existing.getPrice()
                        .compareTo(incoming.getPrice()) != 0) {

                    // Existing entities are managed by this transaction.
                    // Update the price while retaining the row ID and identity.
                    existing.setPrice(incoming.getPrice());

                    if (existingKeys.contains(observationKey)) {
                        updatedKeys.add(observationKey);
                    }
                }
            }
        }

        log.info(
                "CSV import complete: {} new observations; "
                        + "{} updated observations; {} total observations",
                newCount,
                updatedKeys.size(),
                observations.size());

        return new WfpCsvImportResult(
                newCount,
                updatedKeys.size());
    }
}
