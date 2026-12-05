package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.entity.*;
import com.thida.foodpriceforecasting.event.MonitoringUpdatedEvent;
import com.thida.foodpriceforecasting.repository.*;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class MonitoringAggregationService {

    private static final Logger log =
            LoggerFactory.getLogger(MonitoringAggregationService.class);

    private final WfpFoodPriceRepository raw;
    private final RegionalFoodPriceRepository regional;
    private final SpikeDetectionRepository spikes;
    private final RepresentativePriceCalculator representativePrice;
    private final SpikeCalculator spikeCalculator;
    private final ApplicationEventPublisher events;

    private record Group(
            Long regionId,
            Long foodId,
            LocalDate month,
            String unit
    ) {
    }

    private record Series(
            Long regionId,
            Long foodId,
            String unit
    ) {
    }

    @Transactional
    public int rebuild() {
        Map<Group, List<WfpFoodPrice>> groups = new HashMap<>();

        for (WfpFoodPrice price : raw.findAll()) {
            if (!"MMK".equals(price.getCurrency())
                    || !"Retail".equals(price.getPriceType())
                    || !"actual".equals(price.getPriceFlag())) {
                throw new IllegalStateException(
                        "Monitoring requires actual retail MMK observations");
            }

            Group key = new Group(
                    price.getMarket().getRegion().getRegionId(),
                    price.getFood().getFoodId(),
                    price.getObservationDate().withDayOfMonth(1),
                    price.getUnit());

            groups.computeIfAbsent(key, ignored -> new ArrayList<>())
                    .add(price);
        }

        // Only derived monitoring tables are rebuilt.
        spikes.deleteAllInBatch();
        regional.deleteAllInBatch();

        List<RegionalFoodPrice> monthly = new ArrayList<>();

        groups.forEach((key, observations) -> {
            RegionalFoodPrice value = new RegionalFoodPrice();
            value.setRegion(
                    observations.getFirst().getMarket().getRegion());
            value.setFood(observations.getFirst().getFood());
            value.setObservationMonth(key.month());
            value.setUnit(key.unit());
            value.setRepresentativePrice(
                    representativePrice.calculate(
                            observations.stream()
                                    .map(WfpFoodPrice::getPrice)
                                    .toList()));

            monthly.add(value);
        });

        monthly.sort(
                Comparator.comparing(
                        RegionalFoodPrice::getObservationMonth));

        regional.saveAll(monthly);

        Map<Series, RegionalFoodPrice> previous = new HashMap<>();

        for (RegionalFoodPrice value : monthly) {
            Series key = new Series(
                    value.getRegion().getRegionId(),
                    value.getFood().getFoodId(),
                    value.getUnit());

            RegionalFoodPrice before = previous.put(key, value);

            SpikeDetection spike = new SpikeDetection();
            spike.setRegion(value.getRegion());
            spike.setFood(value.getFood());
            spike.setObservationMonth(value.getObservationMonth());
            spike.setUnit(value.getUnit());
            spike.setPercentageChange(
                    spikeCalculator.change(
                            value.getObservationMonth(),
                            value.getRepresentativePrice(),
                            before == null
                                    ? null : before.getObservationMonth(),
                            before == null
                                    ? null : before.getRepresentativePrice()));

            spike.setSpike(
                    spikeCalculator.isSpike(spike.getPercentageChange()));

            spikes.save(spike);
        }

        log.info(
                "Monitoring rebuilt: {} monthly regional records",
                monthly.size());

        // Registered now; forecasting is notified only if this transaction commits.
        events.publishEvent(new MonitoringUpdatedEvent());

        return monthly.size();
    }
}
