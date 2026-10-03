package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.MarketCsvColumn;
import com.thida.foodpriceforecasting.common.PriceCsvColumn;
import com.thida.foodpriceforecasting.common.WfpFoodCategory;
import com.thida.foodpriceforecasting.entity.*;
import com.thida.foodpriceforecasting.repository.*;
import lombok.RequiredArgsConstructor;
import org.apache.commons.csv.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CsvImportService {
    private static final Logger log = LoggerFactory.getLogger(CsvImportService.class);
    private final RegionRepository regions;
    private final MarketRepository markets;
    private final FoodRepository foods;
    private final WfpFoodPriceRepository prices;

    private CSVParser open(Path path, String... required) throws IOException {
        CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true).setTrim(true).get().parse(Files.newBufferedReader(path, StandardCharsets.UTF_8));
        for (String column : required) {
            if (!parser.getHeaderMap().containsKey(column)) {
                parser.close();
                throw new IllegalArgumentException("Missing CSV column '" + column + "' in " + path.getFileName());
            }
        }
        return parser;
    }

    private String required(CSVRecord row, String column) {
        String value = row.get(column);
        if (value.isBlank()) throw new IllegalArgumentException("Blank " + column + " at CSV row " + row.getRecordNumber());
        return value;
    }

    private Region region(String name, Map<String, Region> cache) {
        return cache.computeIfAbsent(name, key -> {
            Region region = new Region();
            region.setRegionName(key);
            return regions.save(region);
        });
    }

    private String key(WfpFoodPrice p) {
        return p.getMarket().getMarketId()
                + "|" + p.getFood().getFoodId()
                + "|" + p.getObservationDate()
                + "|" + p.getUnit()
                + "|" + p.getCurrency()
                + "|" + p.getPriceType()
                + "|" + p.getPriceFlag();
    }

    @Transactional
    public int importFiles(Path marketFile, Path priceFile) throws IOException {
        Map<String, Region> regionCache = new HashMap<>();
        regions.findAll().forEach(r -> regionCache.put(r.getRegionName(), r));

        Map<Long, Market> marketCache = new HashMap<>();
        markets.findAll().forEach(m -> marketCache.put(m.getMarketId(), m));

        Map<Long, Food> foodCache = new HashMap<>();
        foods.findAll().forEach(f -> foodCache.put(f.getFoodId(), f));

        Map<String, BigDecimal> observations = new HashMap<>();
        prices.findAll().forEach(p -> observations.put(key(p), p.getPrice()));

        //import market CSV
        try (CSVParser csv = open(marketFile,
                MarketCsvColumn.MARKET_ID.getColumnName(),
                MarketCsvColumn.MARKET.getColumnName(),
                MarketCsvColumn.ADMIN1.getColumnName(),
                MarketCsvColumn.ADMIN2.getColumnName(),
                MarketCsvColumn.LATITUDE.getColumnName(),
                MarketCsvColumn.LONGITUDE.getColumnName())) {
            for (CSVRecord row : csv) {
                if (row.get(MarketCsvColumn.MARKET_ID.getColumnName()).startsWith("#")) continue; // Optional WFP HXL metadata row.
                Long id = Long.valueOf(required(row, MarketCsvColumn.MARKET_ID.getColumnName()));
                Region region = region(required(row, MarketCsvColumn.ADMIN1.getColumnName()), regionCache);
                Market market = marketCache.get(id);
                if (market == null) {
                    market = new Market();
                    market.setMarketId(id);
                }

                if (market.getRegion() != null && !market.getRegion().getRegionId().equals(region.getRegionId())){
                    throw new IllegalArgumentException("Conflicting admin1 for market " + id);
                }
                market.setRegion(region);
                market.setMarketName(required(row, MarketCsvColumn.MARKET.getColumnName()));
                market.setAdmin2(row.get(MarketCsvColumn.ADMIN2.getColumnName()));
                String latitude = row.get(MarketCsvColumn.LATITUDE.getColumnName());
                String longitude = row.get(MarketCsvColumn.LONGITUDE.getColumnName());
                market.setLatitude(latitude.isBlank() ? null : Double.valueOf(latitude));
                market.setLongitude(longitude.isBlank() ? null : Double.valueOf(longitude));
                marketCache.put(id, markets.save(market));
            }
        }

        // import food price csv
        int count = 0;
        try (CSVParser csv = open(priceFile,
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
                String commodity = row.get(PriceCsvColumn.COMMODITY.getColumnName());
                if(!WfpFoodCategory.containsCommodity(commodity)){
                    continue;
                }

                if (!Constants.ACCEPTED_PRICE_FLAG.equals(row.get(PriceCsvColumn.PRICE_FLAG.getColumnName()))
                        || !Constants.ACCEPTED_PRICE_TYPE.equals(row.get(PriceCsvColumn.PRICE_TYPE.getColumnName()))
                        || !Constants.ACCEPTED_CURRENCY.equals(row.get(PriceCsvColumn.CURRENCY.getColumnName()))){
                    throw new IllegalArgumentException("Unsupported price basis at CSV row " + row.getRecordNumber());
                }

                Long marketId = Long.valueOf(required(row, PriceCsvColumn.MARKET_ID.getColumnName()));
                Market market = marketCache.get(marketId);
                if (market == null) {
                    throw new IllegalArgumentException("Unknown market at CSV row " + row.getRecordNumber());
                }
                if (!market.getRegion().getRegionName().equals(required(row, PriceCsvColumn.ADMIN1.getColumnName()))) {
                    throw new IllegalArgumentException("Market/admin1 mismatch at CSV row " + row.getRecordNumber());
                }

                Long foodId = Long.valueOf(required(row, PriceCsvColumn.COMMODITY_ID.getColumnName()));
                Food food = foodCache.get(foodId);
                if (food == null) {
                    food = new Food();
                    food.setFoodId(foodId);
                    food.setFoodName(required(row, PriceCsvColumn.COMMODITY.getColumnName()));
                    food.setFoodCategory(WfpFoodCategory.getCategory(commodity));
                    food = foods.save(food);
                    foodCache.put(foodId, food);
                } else if (!food.getFoodName().equals(commodity)) {
                    throw new IllegalArgumentException("Conflicting commodity ID " + foodId);
                } else {
                    // Existing managed foods are corrected when the CSV is imported again.
                    food.setFoodCategory(WfpFoodCategory.getCategory(commodity));
                }

                WfpFoodPrice price = new WfpFoodPrice();
                price.setMarket(market);
                price.setFood(food);
                price.setObservationDate(LocalDate.parse(required(row, PriceCsvColumn.DATE.getColumnName())));
                price.setUnit(required(row, PriceCsvColumn.UNIT.getColumnName()));
                price.setCurrency(row.get(PriceCsvColumn.CURRENCY.getColumnName()));
                price.setPriceType(row.get(PriceCsvColumn.PRICE_TYPE.getColumnName()));
                price.setPriceFlag(row.get(PriceCsvColumn.PRICE_FLAG.getColumnName()));
                price.setPrice(new BigDecimal(required(row, PriceCsvColumn.PRICE.getColumnName())));

                if (price.getPrice().signum() < 0 || price.getPrice().scale() > 6
                        || price.getPrice().precision() - price.getPrice().scale() > 13){
                    throw new IllegalArgumentException("Invalid price at CSV row " + row.getRecordNumber());
                }

                BigDecimal previous = observations.putIfAbsent(key(price), price.getPrice());
                if (previous == null) {
                    prices.save(price); count++;
                } else if (previous.compareTo(price.getPrice()) != 0){
                    throw new IllegalArgumentException("Conflicting duplicate observation at CSV row " + row.getRecordNumber());
                }
            }
        }

        log.info("CSV import complete: {} new observations; {} total observations", count, observations.size());
        return count;
    }
}
