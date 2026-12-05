package com.thida.foodpriceforecasting.service;

import com.thida.foodpriceforecasting.client.ForecastClient;
import com.thida.foodpriceforecasting.common.Constants;
import com.thida.foodpriceforecasting.common.ForecastRunStatus;
import com.thida.foodpriceforecasting.config.ForecastProperties;
import com.thida.foodpriceforecasting.dto.*;
import com.thida.foodpriceforecasting.entity.ExternalFactorForecast;
import com.thida.foodpriceforecasting.entity.ForecastResult;
import com.thida.foodpriceforecasting.entity.ForecastRun;
import com.thida.foodpriceforecasting.exception.ForecastClientException;
import com.thida.foodpriceforecasting.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes forecasting outside database transactions and saves complete
 * successful results atomically.
 *
 * Preparation failures occur before an attempt is created.
 * If recording FAILED is impossible, the exception propagates and startup
 * recovery handles any remaining RUNNING record.
 */
@Service
public class ForecastService {

    private static final Logger log =
            LoggerFactory.getLogger(ForecastService.class);

    private final ForecastPreparationService preparation;
    private final ForecastClient client;
    private final ForecastRunRepository runs;
    private final ForecastResultRepository results;
    private final ExternalFactorForecastRepository externalForecasts;
    private final RegionRepository regions;
    private final FoodRepository foods;
    private final ForecastProperties properties;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final AtomicBoolean executing = new AtomicBoolean();
    private final JsonMapper json = JsonMapper.builder().build();

    public ForecastService(
            ForecastPreparationService preparation,
            ForecastClient client,
            ForecastRunRepository runs,
            ForecastResultRepository results,
            ExternalFactorForecastRepository externalForecasts,
            RegionRepository regions,
            FoodRepository foods,
            ForecastProperties properties,
            PlatformTransactionManager transactionManager,
            @Qualifier("forecastPreparationClock") Clock clock
    ) {
        properties.validate();
        this.preparation = preparation;
        this.client = client;
        this.runs = runs;
        this.results = results;
        this.externalForecasts = externalForecasts;
        this.regions = regions;
        this.foods = foods;
        this.properties = properties;
        this.clock = clock;

        transactions = new TransactionTemplate(transactionManager);
        transactions.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public ForecastRun execute(ForecastPreparationSelection selection) {
        beginExecution();

        try {
            ForecastPreparationRequest request =
                    freshRequest(preparation.prepare(selection));

            return executePrepared(request, null, false);
        } finally {
            executing.set(false);
        }
    }

    // Automatic retry: retain the group, delay and attempt budget.
    public ForecastRun retry(Long failedRunId) {
        return retryInternal(failedRunId, false);
    }

    // Explicit manual recovery: start a new group immediately.
    public ForecastRun recover(Long failedRunId) {
        return retryInternal(failedRunId, true);
    }

    private ForecastRun retryInternal(Long failedRunId, boolean manual) {
        beginExecution();

        try {
            ForecastRun previous = transactions.execute(status -> {
                ForecastRun run = loadRun(failedRunId);
                validateRetry(run, manual);
                return run;
            });

            ForecastPreparationRequest request = freshRequest(
                    preparation.prepare(new ForecastPreparationSelection(
                            previous.getRegion().getRegionId(),
                            previous.getFood().getFoodId(),
                            previous.getUnit())));

            if (!request.forecastOrigin().equals(
                    previous.getForecastOrigin())) {
                throw new IllegalStateException(
                        "WFP origin has advanced; execute the new origin "
                                + "instead of retrying the old operation");
            }

            return executePrepared(request, previous, manual);
        } finally {
            executing.set(false);
        }
    }

    private ForecastRun executePrepared(
            ForecastPreparationRequest request,
            ForecastRun previous,
            boolean manual
    ) {
        String inputFingerprint = fingerprint(
                request, properties.getModelRevision());

        String externalFingerprint = externalFingerprint(
                request, properties.getModelRevision());

        ForecastRun attempt = transactions.execute(status -> {
            ForecastRun parent = null;

            if (previous != null) {
                parent = loadRun(previous.getForecastRunId());
                validateRetry(parent, manual);
            }

            ForecastRun existing = runs
                    .findFirstByInputFingerprintAndStatusOrderByForecastRunIdDesc(
                            inputFingerprint,
                            ForecastRunStatus.SUCCESS)
                    .orElse(null);

            if (existing != null) {
                verifyComplete(existing);

                if (parent != null) {
                    parent.setNextRetryAt(null);
                    runs.saveAndFlush(parent);
                }

                return existing;
            }

            if (parent == null) {
                ForecastRun latest = runs
                        .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndForecastOriginAndRetryGroupIdIsNotNullOrderByForecastRunIdDesc(
                                request.regionId(),
                                request.foodId(),
                                request.unit(),
                                request.forecastOrigin())
                        .orElse(null);

                if (latest != null
                        && latest.getStatus() != ForecastRunStatus.SUCCESS) {
                    throw new IllegalStateException(
                            "An unfinished or failed cycle already exists. "
                                    + "Use retry or explicit manual recovery.");
                }
            } else {
                parent.setNextRetryAt(null);
                runs.saveAndFlush(parent);
            }

            boolean newGroup = parent == null || manual;

            ForecastRun run = new ForecastRun();
            run.setRequestId(request.requestId());
            run.setRegion(regions.getReferenceById(request.regionId()));
            run.setFood(foods.getReferenceById(request.foodId()));
            run.setUnit(request.unit());
            run.setTrainingStartMonth(
                    request.diagnostics().trainingStartMonth());
            run.setTrainingEndMonth(
                    request.diagnostics().trainingEndMonth());
            run.setForecastOrigin(request.forecastOrigin());
            run.setPreparedAt(request.preparedAt());
            run.setDataAgeMonths(request.diagnostics().dataAgeMonths());
            run.setHorizon(request.horizon());
            run.setInputFingerprint(inputFingerprint);
            run.setExternalInputFingerprint(externalFingerprint);
            run.setModelRevision(properties.getModelRevision());

            run.setRetryGroupId(newGroup
                    ? request.requestId()
                    : parent.getRetryGroupId());

            run.setAttemptNumber(newGroup
                    ? 1
                    : parent.getAttemptNumber() + 1);

            Instant now = clock.instant();
            run.setStatus(ForecastRunStatus.RUNNING);
            run.setCreatedAt(now);
            run.setStartedAt(now);

            return runs.saveAndFlush(run);
        });

        if (attempt.getStatus() == ForecastRunStatus.SUCCESS) {
            return attempt;
        }

        ForecastPreparationRequest wireRequest;
        ForecastResponse response;

        try {
            wireRequest = transactions.execute(status -> {
                ForecastRun owner = findExternalOwner(externalFingerprint);

                if (owner == null) {
                    return request;
                }

                ReusableExternalForecast bundle = loadOwnerBundle(
                        owner, request, externalFingerprint);

                return request.withReusableExternalForecast(bundle);
            });

            // No database transaction is active during this single POST.
            response = client.generate(wireRequest);

            // Also protects persistence when tests supply a mocked client.
            ForecastClient.validateResponse(wireRequest, response);

        } catch (RuntimeException exception) {
            return failFromException(
                    attempt.getForecastRunId(), exception);
        }

        if (response.status() == ForecastRunStatus.FAILED) {
            return recordFailure(
                    attempt.getForecastRunId(),
                    response.errorMessage(),
                    false);
        }

        try {
            return transactions.execute(status -> {
                ForecastRun run = loadRun(attempt.getForecastRunId());

                if (run.getStatus() != ForecastRunStatus.RUNNING) {
                    throw new IllegalStateException(
                            "Only a RUNNING attempt can complete");
                }

                ForecastClient.validateResponse(wireRequest, response);

                ForecastRun owner = null;
                ReusableExternalForecast returned =
                        ReusableExternalForecast.fromResponse(response);
                returned.validateMonths(request.forecastMonths());

                if (wireRequest.reusableExternalForecast() != null) {
                    owner = findExternalOwner(externalFingerprint);

                    if (owner == null) {
                        throw new IllegalStateException(
                                "The reusable external forecast owner "
                                        + "disappeared during execution");
                    }

                    // Recheck the persisted source inside the success transaction.
                    loadOwnerBundle(owner, request, externalFingerprint)
                            .validateResponse(response);
                }

                var snapshots = new ArrayList<ForecastResult>();

                for (ForecastMonthPrediction prediction
                        : response.forecasts()) {
                    ForecastResult row = new ForecastResult();
                    row.setForecastRun(run);
                    row.setForecastMonth(prediction.month());
                    row.setPredictedFoodPrice(prediction.foodPrice());
                    row.setPredictedRainfallMm(prediction.rainfallMm());
                    row.setPredictedConflictEvents(
                            prediction.conflictEvents());
                    row.setPredictedExchangeRate(prediction.exchangeRate());
                    snapshots.add(row);
                }

                // Preserve the existing snapshot insertion and rollback behavior.
                results.saveAll(snapshots);
                results.flush();

                if (owner == null) {
                    var sharedRows =
                            new ArrayList<ExternalFactorForecast>();

                    for (ExternalFactorPrediction prediction
                            : returned.forecasts()) {
                        ExternalFactorForecast row =
                                new ExternalFactorForecast();
                        row.setOwnerRun(run);
                        row.setForecastMonth(prediction.month());
                        row.setPredictedRainfallMm(prediction.rainfallMm());
                        row.setPredictedConflictEvents(
                                prediction.conflictEvents());
                        row.setPredictedExchangeRate(
                                prediction.exchangeRate());
                        sharedRows.add(row);
                    }

                    externalForecasts.saveAll(sharedRows);
                    externalForecasts.flush();
                    run.setExternalForecastRun(run);
                } else {
                    run.setExternalForecastRun(owner);
                }

                run.setModelName(
                        response.models().foodPrice().modelName());
                run.setModelMetadata(
                        json.writeValueAsString(response.models()));
                run.setStatus(ForecastRunStatus.SUCCESS);
                run.setCompletedAt(clock.instant());
                run.setRetryable(false);
                run.setNextRetryAt(null);
                run.setErrorMessage(null);

                return runs.saveAndFlush(run);
            });

        } catch (RuntimeException exception) {
            return failFromException(
                    attempt.getForecastRunId(), exception);
        }
    }

    private ForecastRun findExternalOwner(String externalFingerprint) {
        var matching = runs
                .findByExternalInputFingerprintAndStatusOrderByForecastRunIdAsc(
                        externalFingerprint,
                        ForecastRunStatus.SUCCESS);

        if (matching.isEmpty()) {
            return null;
        }

        // With the single-instance execution guard, the first successful
        // matching run is the owner; subsequent matching runs reference it.
        ForecastRun owner = matching.getFirst();
        Long ownerId = owner.getForecastRunId();

        if (owner.getExternalForecastRun() == null
                || !Objects.equals(
                ownerId,
                owner.getExternalForecastRun().getForecastRunId())) {
            throw invalidOwner(
                    ownerId, "the first successful run is not self-owning");
        }

        for (ForecastRun run : matching) {
            if (run.getExternalForecastRun() == null
                    || !Objects.equals(
                    ownerId,
                    run.getExternalForecastRun().getForecastRunId())) {
                throw invalidOwner(
                        ownerId, "matching successful runs disagree on ownership");
            }
        }

        return owner;
    }

    private ReusableExternalForecast loadOwnerBundle(
            ForecastRun owner,
            ForecastPreparationRequest request,
            String externalFingerprint
    ) {
        Long ownerId = owner.getForecastRunId();

        try {
            if (owner.getStatus() != ForecastRunStatus.SUCCESS
                    || owner.getExternalForecastRun() == null
                    || !Objects.equals(
                    ownerId,
                    owner.getExternalForecastRun().getForecastRunId())
                    || !Objects.equals(
                    externalFingerprint,
                    owner.getExternalInputFingerprint())
                    || !Objects.equals(
                    request.regionId(),
                    owner.getRegion().getRegionId())
                    || !Objects.equals(
                    properties.getModelRevision(),
                    owner.getModelRevision())
                    || owner.getHorizon() != Constants.FORECAST_HORIZON
                    || owner.getHorizon() != request.horizon()
                    || !Objects.equals(
                    request.forecastOrigin(),
                    owner.getForecastOrigin())
                    || !Objects.equals(
                    request.diagnostics().trainingStartMonth(),
                    owner.getTrainingStartMonth())
                    || !Objects.equals(
                    request.diagnostics().trainingEndMonth(),
                    owner.getTrainingEndMonth())) {
                throw new IllegalStateException(
                        "owner identifiers, dates or model revision do not match");
            }

            var sharedRows = externalForecasts.findForOwner(ownerId);
            var snapshots = results.findForRun(ownerId);

            if (sharedRows.size() != Constants.FORECAST_HORIZON
                    || snapshots.size() != Constants.FORECAST_HORIZON) {
                throw new IllegalStateException(
                        "owner does not contain all monthly records");
            }

            if (owner.getModelMetadata() == null
                    || owner.getModelMetadata().isBlank()) {
                throw new IllegalStateException(
                        "owner model metadata is missing");
            }

            ForecastModelInformation metadata = json.readValue(
                    owner.getModelMetadata(),
                    ForecastModelInformation.class);

            if (metadata.foodPrice() == null
                    || metadata.foodPrice().modelName() == null
                    || metadata.foodPrice().modelName().isBlank()
                    || metadata.foodPrice().parameters().isEmpty()
                    || !Objects.equals(
                    metadata.foodPrice().modelName(),
                    owner.getModelName())) {
                throw new IllegalStateException(
                        "owner food-price model metadata is invalid");
            }

            var predictions = new ArrayList<ExternalFactorPrediction>();

            for (int index = 0;
                 index < Constants.FORECAST_HORIZON;
                 index++) {
                ExternalFactorForecast shared = sharedRows.get(index);
                ForecastResult snapshot = snapshots.get(index);
                var expectedMonth = request.forecastMonths().get(index);

                if (!expectedMonth.equals(shared.getForecastMonth())
                        || !expectedMonth.equals(snapshot.getForecastMonth())
                        || snapshot.getPredictedFoodPrice() == null
                        || snapshot.getPredictedFoodPrice().signum() <= 0
                        || !sameNumber(
                        shared.getPredictedRainfallMm(),
                        snapshot.getPredictedRainfallMm())
                        || !sameNumber(
                        shared.getPredictedConflictEvents(),
                        snapshot.getPredictedConflictEvents())
                        || !sameNumber(
                        shared.getPredictedExchangeRate(),
                        snapshot.getPredictedExchangeRate())) {
                    throw new IllegalStateException(
                            "external records disagree with the requested "
                                    + "months or owner snapshots");
                }

                predictions.add(new ExternalFactorPrediction(
                        shared.getForecastMonth(),
                        shared.getPredictedRainfallMm(),
                        shared.getPredictedConflictEvents(),
                        shared.getPredictedExchangeRate()));
            }

            ReusableExternalForecast bundle =
                    new ReusableExternalForecast(
                            predictions,
                            new ExternalFactorModelInformation(
                                    metadata.rainfall(),
                                    metadata.conflict(),
                                    metadata.exchangeRate()));

            bundle.validateMonths(request.forecastMonths());
            return bundle;

        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "External forecast owner " + ownerId
                            + " is incomplete or corrupted: "
                            + exception.getMessage(),
                    exception);
        }
    }

    private static IllegalStateException invalidOwner(
            Long ownerId,
            String reason
    ) {
        return new IllegalStateException(
                "External forecast owner " + ownerId
                        + " is incomplete or corrupted: " + reason);
    }

    private static boolean sameNumber(
            BigDecimal first,
            BigDecimal second
    ) {
        return first != null
                && second != null
                && first.compareTo(second) == 0;
    }

    private ForecastRun failFromException(
            Long runId,
            RuntimeException exception
    ) {
        log.error("Forecast attempt {} failed", runId, exception);

        boolean retryable =
                exception instanceof ForecastClientException clientException
                        && clientException.isRetryable();

        try {
            return recordFailure(
                    runId,
                    exception.getMessage(),
                    retryable);
        } catch (RuntimeException persistenceFailure) {
            persistenceFailure.addSuppressed(exception);
            throw persistenceFailure;
        }
    }

    private ForecastRun recordFailure(
            Long runId,
            String message,
            boolean retryable
    ) {
        return transactions.execute(status -> {
            ForecastRun run = loadRun(runId);

            if (run.getStatus() == ForecastRunStatus.SUCCESS) {
                return run;
            }

            Instant now = clock.instant();

            run.setStatus(ForecastRunStatus.FAILED);
            run.setFailedAt(now);
            run.setCompletedAt(now);
            run.setRetryable(retryable);
            run.setErrorMessage(limitMessage(message));

            run.setNextRetryAt(
                    retryable && run.getAttemptNumber() < Constants.MAX_ATTEMPTS
                            ? now.plus(properties.getRetryDelay())
                            : null);

            return runs.saveAndFlush(run);
        });
    }

    private void validateRetry(ForecastRun run, boolean manual) {
        if (run.getStatus() != ForecastRunStatus.FAILED
                || run.getRetryGroupId() == null
                || run.getFailedAt() == null) {
            throw new IllegalStateException(
                    "A tracked FAILED attempt is required");
        }

        ForecastRun latestInGroup = runs
                .findFirstByRetryGroupIdOrderByAttemptNumberDesc(
                        run.getRetryGroupId())
                .orElseThrow();

        if (!Objects.equals(
                latestInGroup.getForecastRunId(),
                run.getForecastRunId())) {
            throw new IllegalStateException(
                    "Only the latest attempt in a retry group can be retried");
        }

        ForecastRun latestForSelection = runs
                .findFirstByRegion_RegionIdAndFood_FoodIdAndUnitAndForecastOriginAndRetryGroupIdIsNotNullOrderByForecastRunIdDesc(
                        run.getRegion().getRegionId(),
                        run.getFood().getFoodId(),
                        run.getUnit(),
                        run.getForecastOrigin())
                .orElseThrow();

        if (!Objects.equals(
                latestForSelection.getForecastRunId(),
                run.getForecastRunId())) {
            throw new IllegalStateException(
                    "A newer attempt exists for this selection and origin");
        }

        if (manual) {
            return;
        }

        if (run.getAttemptNumber() >= Constants.MAX_ATTEMPTS) {
            throw new IllegalStateException(
                    "The automatic retry budget of "
                            + Constants.MAX_ATTEMPTS
                            + " attempts is exhausted");
        }

        if (!run.isRetryable()) {
            throw new IllegalStateException(
                    "This failure requires explicit manual recovery");
        }

        if (run.getNextRetryAt() == null) {
            throw new IllegalStateException(
                    "No automatic retry is pending");
        }

        if (clock.instant().isBefore(run.getNextRetryAt())) {
            throw new IllegalStateException(
                    "Automatic retry is not due until "
                            + run.getNextRetryAt());
        }
    }

    private void verifyComplete(ForecastRun run) {
        var rows = results.findForRun(run.getForecastRunId());

        if (rows.size() != run.getHorizon()) {
            throw new IllegalStateException(
                    "Existing SUCCESS run has incomplete results");
        }

        for (int index = 0; index < rows.size(); index++) {
            if (!run.getForecastOrigin().plusMonths(index + 1L)
                    .equals(rows.get(index).getForecastMonth())) {
                throw new IllegalStateException(
                        "Existing SUCCESS run has incorrect forecast months");
            }
        }
    }

    private ForecastRun loadRun(Long id) {
        return runs.findById(id).orElseThrow(() ->
                new IllegalArgumentException(
                        "Forecast run not found: " + id));
    }

    private void beginExecution() {
        if (TransactionSynchronizationManager
                .isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Call ForecastService outside an existing transaction");
        }

        if (!executing.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "A forecast execution is already in progress");
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void recoverAtStartup() {
        try {
            int recovered = recoverStaleRunningRuns();

            if (recovered > 0) {
                log.warn(
                        "Recovered {} interrupted forecast attempts",
                        recovered);
            }
        } catch (RuntimeException exception) {
            log.error(
                    "Forecast startup recovery failed; "
                            + "manual recovery is required",
                    exception);
        }
    }

    public int recoverStaleRunningRuns() {
        beginExecution();

        try {
            return transactions.execute(status -> {
                var interrupted = runs.findByStatus(
                        ForecastRunStatus.RUNNING);

                Instant now = clock.instant();

                for (ForecastRun run : interrupted) {
                    run.setStatus(ForecastRunStatus.FAILED);
                    run.setFailedAt(now);
                    run.setCompletedAt(now);
                    run.setRetryable(false);
                    run.setNextRetryAt(null);
                    run.setErrorMessage(
                            "Application restarted while forecast was RUNNING; "
                                    + "outcome unknown. Manual recovery required.");
                }

                runs.saveAll(interrupted);
                runs.flush();

                return interrupted.size();
            });
        } finally {
            executing.set(false);
        }
    }

    private static ForecastPreparationRequest freshRequest(
            ForecastPreparationRequest prepared
    ) {
        return new ForecastPreparationRequest(
                UUID.randomUUID(),
                prepared.contractVersion(),
                prepared.regionId(),
                prepared.foodId(),
                prepared.unit(),
                prepared.currency(),
                prepared.preparedAt(),
                prepared.forecastOrigin(),
                prepared.horizon(),
                prepared.forecastMonths(),
                prepared.history(),
                prepared.diagnostics());
    }

    // Existing complete input fingerprint calculation is unchanged.
    static String fingerprint(
            ForecastPreparationRequest request,
            String modelRevision
    ) {
        JsonMapper mapper = JsonMapper.builder().build();
        ArrayNode data = mapper.createArrayNode();

        data.add(modelRevision);
        data.add(request.contractVersion());
        data.add(request.regionId());
        data.add(request.foodId());
        data.add(request.unit());
        data.add(request.currency());
        data.add(request.forecastOrigin().toString());
        data.add(request.horizon());

        ArrayNode months = data.addArray();

        request.forecastMonths().forEach(month ->
                months.add(month.toString()));

        ArrayNode history = data.addArray();

        for (ForecastHistoryMonth month : request.history()) {
            ArrayNode row = history.addArray();
            row.add(month.month().toString());
            row.add(canonical(month.foodPrice()));
            row.add(canonical(month.rainfallMm()));
            row.add(canonical(month.conflictEvents()));
            row.add(canonical(month.exchangeRate()));
        }

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(mapper.writeValueAsBytes(data));

            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception);
        }
    }

    static String externalFingerprint(
            ForecastPreparationRequest request,
            String modelRevision
    ) {
        JsonMapper mapper = JsonMapper.builder().build();
        ArrayNode data = mapper.createArrayNode();

        data.add(modelRevision);
        data.add(request.contractVersion());
        data.add(request.regionId());
        data.add(request.currency());
        data.add(request.forecastOrigin().toString());
        data.add(request.horizon());

        ArrayNode months = data.addArray();
        request.forecastMonths().forEach(month ->
                months.add(month.toString()));

        ArrayNode history = data.addArray();

        for (ForecastHistoryMonth month : request.history()) {
            ArrayNode row = history.addArray();
            row.add(month.month().toString());
            row.add(canonical(month.rainfallMm()));
            row.add(canonical(month.conflictEvents()));
            row.add(canonical(month.exchangeRate()));
        }

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(mapper.writeValueAsBytes(data));

            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is unavailable",
                    exception);
        }
    }

    private static String canonical(BigDecimal value) {
        return value == null
                ? null
                : value.stripTrailingZeros().toPlainString();
    }

    private static String limitMessage(String message) {
        if (message == null || message.isBlank()) {
            return "Forecast attempt failed";
        }

        return message.substring(0, Math.min(message.length(), 2000));
    }
}



