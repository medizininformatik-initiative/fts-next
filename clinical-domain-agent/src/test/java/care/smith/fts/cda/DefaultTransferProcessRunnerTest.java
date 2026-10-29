package care.smith.fts.cda;

import static care.smith.fts.test.LogRecorder.recordLog;
import static care.smith.fts.test.LogRecorder.stackTraces;
import static ch.qos.logback.classic.Level.toLevel;
import static java.lang.Thread.sleep;
import static org.assertj.core.api.Assertions.assertThat;
import static reactor.core.publisher.Flux.fromIterable;
import static reactor.core.publisher.Mono.just;
import static reactor.test.StepVerifier.create;

import care.smith.fts.api.*;
import care.smith.fts.api.CohortEntry.Consented;
import care.smith.fts.api.CohortEntry.Excluded;
import care.smith.fts.api.CohortEntry.NotConsented;
import care.smith.fts.api.ConsentedPatient;
import care.smith.fts.api.cda.BundleSender;
import care.smith.fts.api.cda.BundleSender.Result;
import care.smith.fts.api.cda.DataSelector;
import care.smith.fts.api.cda.Deidentificator;
import care.smith.fts.cda.TransferProcessRunner.PatientError;
import care.smith.fts.cda.TransferProcessRunner.Phase;
import care.smith.fts.cda.TransferProcessRunner.Step;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.hl7.fhir.r4.model.Bundle;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import tools.jackson.databind.ObjectMapper;

class DefaultTransferProcessRunnerTest {

  private static final String PATIENT_IDENTIFIER = "patient-150622";
  private static final ConsentedPatient PATIENT =
      new ConsentedPatient(PATIENT_IDENTIFIER, "system");
  private static final String PATIENT_IDENTIFIER_2 = "patient-142391";
  private static final ConsentedPatient PATIENT_2 =
      new ConsentedPatient(PATIENT_IDENTIFIER_2, "system");
  private static final String PATIENT_IDENTIFIER_3 = "patient-293847";
  private static final ConsentedPatient PATIENT_3 =
      new ConsentedPatient(PATIENT_IDENTIFIER_3, "system");

  private DefaultTransferProcessRunner runner;

  private final TransferProcessRunnerConfig config;
  private final TransferProcessConfig rawConfig = new TransferProcessConfig(null, null, null, null);

  DefaultTransferProcessRunnerTest() {
    config = new TransferProcessRunnerConfig(64, 64, 2, 4, Duration.ofSeconds(3));
  }

  @BeforeEach
  void setUp() {
    runner = new DefaultTransferProcessRunner(new ObjectMapper(), config);
  }

  @Test
  void runMockTestSuccessfully() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.sentBundles()).isEqualTo(1);
          assertThat(r.skippedBundles()).isEqualTo(0);
        })
        .verifyComplete();
  }

  @Test
  void dataOfExcludedPatientIsNotSelected() {
    var selected = new ConcurrentLinkedQueue<String>();
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.just(new Consented(PATIENT), new Excluded(PATIENT_IDENTIFIER_2, "reason")),
            p -> {
              selected.add(p.identifier());
              return fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p)));
            },
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());

    create(runner.status(processId))
        .assertNext(r -> assertThat(r.sentBundles()).isEqualTo(1))
        .verifyComplete();
    assertThat(selected).containsExactly(PATIENT_IDENTIFIER);
  }

  @Test
  void excludedPatientIsRecordedAsFailedPatient() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                Flux.just(
                    new Consented(PATIENT), new Excluded(PATIENT_IDENTIFIER_2, "Faulty consent")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED);
          assertThat(r.totalPatients()).isEqualTo(1);
          assertThat(r.excludedPatients()).isEqualTo(1);
          assertThat(r.skippedBundles()).isEqualTo(0);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors ->
            assertThat(errors)
                .containsExactly(
                    new PatientError(PATIENT_IDENTIFIER_2, Step.SELECT_COHORT, "Faulty consent")))
        .verifyComplete();
  }

  @Test
  void runWithOnlyExcludedPatientsCompletes() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.just(new Excluded(PATIENT_IDENTIFIER, "Faulty consent")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.COMPLETED))
        .verifyComplete();
  }

  @Test
  void runWithExcludedPatientAndPatientErrorCompletesWithError() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                Flux.just(
                    new Consented(PATIENT), new Excluded(PATIENT_IDENTIFIER_2, "Faulty consent")),
            p -> Flux.error(new RuntimeException("Cannot select data")),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED_WITH_ERROR);
          assertThat(r.excludedPatients()).isEqualTo(1);
          assertThat(r.skippedBundles()).isEqualTo(1);
        })
        .verifyComplete();
  }

  @Test
  void requestedPatientWithoutConsentIsRecordedAsFailedPatient() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                Flux.just(
                    new Consented(PATIENT),
                    new Excluded(PATIENT_IDENTIFIER_2, "Faulty consent"),
                    new NotConsented(PATIENT_IDENTIFIER_3)),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var requested =
        List.of(PATIENT_IDENTIFIER, PATIENT_IDENTIFIER_2, PATIENT_IDENTIFIER_3, "patient-unknown");
    var processId = runner.start(process, requested);
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED);
          assertThat(r.excludedPatients()).isEqualTo(3);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors ->
            assertThat(errors)
                .containsExactly(
                    new PatientError(PATIENT_IDENTIFIER_2, Step.SELECT_COHORT, "Faulty consent"),
                    new PatientError(
                        PATIENT_IDENTIFIER_3,
                        Step.SELECT_COHORT,
                        "No consent covering all required policies"),
                    new PatientError("patient-unknown", Step.SELECT_COHORT, "No consent found")))
        .verifyComplete();
  }

  @Test
  void patientExcludedAndConsentedByTheSelectionIsTransferredAndNotRecorded() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                Flux.just(
                    new Excluded(PATIENT_IDENTIFIER, "Faulty consent"), new Consented(PATIENT)),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED);
          assertThat(r.sentBundles()).isEqualTo(1);
          assertThat(r.excludedPatients()).isEqualTo(0);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors -> assertThat(errors).isEmpty())
        .verifyComplete();
  }

  @Test
  void patientExcludedTwiceIsRecordedOnce() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                Flux.just(
                    new Excluded(PATIENT_IDENTIFIER, "Faulty consent"),
                    new Excluded(PATIENT_IDENTIFIER, "Faulty consent")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> assertThat(r.excludedPatients()).isEqualTo(1))
        .verifyComplete();
  }

  @Test
  void requestedPatientWithoutConsentIsRecordedOnce() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.empty(),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of(PATIENT_IDENTIFIER, PATIENT_IDENTIFIER));
    waitForCompletion(processId);

    create(runner.failedPatients(processId))
        .assertNext(errors -> assertThat(errors).hasSize(1))
        .verifyComplete();
  }

  @Test
  void patientsWithoutConsentAreNotRecordedWhenSelectingAllPatients() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.COMPLETED))
        .verifyComplete();
  }

  @Test
  void requestedPatientsAreNotRecordedWhenCohortSelectionFails() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.error(new RuntimeException("Cohort fetch boom")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of(PATIENT_IDENTIFIER));
    waitForCompletion(processId);

    create(runner.failedPatients(processId))
        .assertNext(errors -> assertThat(errors).isEmpty())
        .verifyComplete();
  }

  @ParameterizedTest
  @ValueSource(strings = {"INFO", "TRACE"})
  void logsContainNoPatientIdentifiers(String level) {
    var patients =
        IntStream.range(0, 5).mapToObj(i -> new ConsentedPatient("pid-" + i, "system")).toList();
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                fromIterable(patients)
                    .<CohortEntry>map(Consented::new)
                    .concatWithValues(new Excluded("pid-excluded", "Faulty consent")),
            p ->
                p.identifier().equals("pid-1")
                    ? Flux.error(new RuntimeException("No data for " + p.identifier()))
                    : fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            failOnSecondCall(new TransportBundle(new Bundle(), "transferId")),
            failOnSecondCall(new Result()));

    var events =
        recordRunnerLog(
            toLevel(level),
            () -> waitForCompletion(runner.start(process, List.of("pid-0", "pid-missing"))));

    assertThat(events)
        .extracting(ILoggingEvent::getFormattedMessage)
        .noneMatch(m -> m.contains("pid-"));
    assertThat(events)
        .filteredOn(e -> e.getLevel() == Level.ERROR)
        .extracting(ILoggingEvent::getFormattedMessage)
        .hasSize(3)
        .allMatch(m -> m.contains("failed_patients"));
  }

  @Test
  void errorInCohortSelectorIsFatal() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.error(new Throwable("Error fetching consented patients")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "tIDMapName")),
            b -> Mono.just(new Result()));

    var processId = runner.start(process, List.of());
    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.FATAL);
          assertThat(r.sentBundles()).isEqualTo(0);
          assertThat(r.skippedBundles()).isEqualTo(0);
          assertThat(r.error()).isEqualTo("Throwable");
        })
        .verifyComplete();
  }

  @Test
  void errorWithoutMessageInCohortSelectorIsReportedByType() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.error(new IllegalStateException()),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "tIDMapName")),
            b -> Mono.just(new Result()));

    var processId = runner.start(process, List.of());
    create(runner.status(processId))
        .assertNext(r -> assertThat(r.error()).isEqualTo("IllegalStateException"))
        .verifyComplete();
  }

  @Test
  void unexpectedPipelineErrorIsFatal() {
    DataSelector throwingSelector =
        p -> {
          throw new RuntimeException("Data selector boom");
        };
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            throwingSelector,
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.FATAL);
          assertThat(r.sentBundles()).isEqualTo(0);
          assertThat(r.skippedBundles()).isEqualTo(0);
          assertThat(r.error()).isEqualTo("RuntimeException");
        })
        .verifyComplete();
  }

  @Test
  void unexpectedPipelineErrorIsLoggedByTypeWithStacktraceAtTrace() {
    DataSelector throwingSelector =
        p -> {
          throw new RuntimeException("Data selector boom");
        };
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            throwingSelector,
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var events =
        recordRunnerLog(Level.TRACE, () -> waitForCompletion(runner.start(process, List.of())));

    var event = firstErrorContaining(events, "Unexpected pipeline error");
    assertThat(event.getFormattedMessage())
        .contains("RuntimeException")
        .contains("see /api/v2/process/status/")
        .doesNotContain("boom")
        .doesNotContain("\tat ");
    assertThat(stackTraces(events)).containsExactly("Data selector boom");
  }

  @Test
  void fatalErrorNamesTypesOfCauseChainOnly() {
    var cause = new IllegalStateException("/Patient?identifier=sys|pid-4711");
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.error(new RuntimeException("Retries exhausted: 3/3", cause)),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "tIDMapName")),
            b -> Mono.just(new Result()));

    var processId = runner.start(process, List.of());
    create(runner.status(processId))
        .assertNext(r -> assertThat(r.error()).isEqualTo("RuntimeException(IllegalStateException)"))
        .verifyComplete();
  }

  @Test
  void unexpectedPipelineErrorLogsStackTraceWithoutMessagesAtError() {
    DataSelector throwingSelector =
        p -> {
          throw new RuntimeException("boom", new IllegalStateException("cause boom"));
        };
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            throwingSelector,
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var events =
        recordRunnerLog(Level.ERROR, () -> waitForCompletion(runner.start(process, List.of())));

    var event = firstErrorContaining(events, "Unexpected pipeline error");
    assertThat(event.getFormattedMessage())
        .contains("\njava.lang.RuntimeException\n\tat ")
        .contains("\nCaused by: java.lang.IllegalStateException\n\t... ")
        .doesNotContain("boom");
    assertThat(event.getThrowableProxy()).isNull();
  }

  @Test
  void cohortSelectorErrorLogsStackTraceWithoutMessagesAtError() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.error(new RuntimeException("Cohort fetch boom")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "tIDMapName")),
            b -> Mono.just(new Result()));

    var events =
        recordRunnerLog(Level.ERROR, () -> waitForCompletion(runner.start(process, List.of())));

    assertThat(firstErrorContaining(events, "Cohort selection failed").getFormattedMessage())
        .contains("\njava.lang.RuntimeException\n\tat ")
        .doesNotContain("boom");
  }

  @Test
  void cohortSelectorErrorIsLoggedByTypeWithStacktraceAtTrace() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> Flux.error(new RuntimeException("Cohort fetch boom")),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "tIDMapName")),
            b -> Mono.just(new Result()));

    var events =
        recordRunnerLog(Level.TRACE, () -> waitForCompletion(runner.start(process, List.of())));

    var event = firstErrorContaining(events, "Cohort selection failed");
    assertThat(event.getFormattedMessage())
        .contains("RuntimeException")
        .contains("see /api/v2/process/status/")
        .doesNotContain("boom");
    assertThat(event.getThrowableProxy()).isNull();
    assertThat(stackTraces(events)).containsExactly("Cohort fetch boom");
  }

  @Test
  void patientExcludedBeforeCohortSelectionFailsIsRecorded() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids ->
                Flux.<CohortEntry>just(new Excluded(PATIENT_IDENTIFIER, "Faulty consent"))
                    .concatWith(Flux.error(new RuntimeException("Cannot fetch next page"))),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of(PATIENT_IDENTIFIER, PATIENT_IDENTIFIER_2));
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.FATAL);
          assertThat(r.excludedPatients()).isEqualTo(1);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors ->
            assertThat(errors)
                .containsExactly(
                    new PatientError(PATIENT_IDENTIFIER, Step.SELECT_COHORT, "Faulty consent")))
        .verifyComplete();
  }

  @Test
  void nullIdentifierEndsProcessFatal() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, Arrays.asList(PATIENT_IDENTIFIER, null));
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.FATAL))
        .verifyComplete();
  }

  @Test
  void queuedProcessWithNullIdentifierEndsFatalAndLetsOthersComplete() {
    var singleRunner =
        new DefaultTransferProcessRunner(
            new ObjectMapper(),
            new TransferProcessRunnerConfig(64, 64, 1, 4, Duration.ofSeconds(3)));
    var gate = new CompletableFuture<Void>();
    var gated =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p ->
                Flux.just(new ConsentedPatientBundle(new Bundle(), p))
                    .delayUntil(v -> Mono.fromFuture(gate)),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));
    var fast =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var firstId = singleRunner.start(gated, List.of());
    var queuedId = singleRunner.start(fast, Arrays.asList(PATIENT_IDENTIFIER, null));
    var thirdId = singleRunner.start(fast, List.of());
    gate.complete(null);
    waitForCompletion(singleRunner, firstId);
    waitForCompletion(singleRunner, queuedId);
    waitForCompletion(singleRunner, thirdId);

    create(singleRunner.status(queuedId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.FATAL))
        .verifyComplete();
    create(singleRunner.status(thirdId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.COMPLETED))
        .verifyComplete();
  }

  @Test
  void startMultipleProcessesWithQueueing() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b ->
                just(new TransportBundle(new Bundle(), "transferId"))
                    .delayElement(Duration.ofMillis(100)),
            b -> just(new Result()));

    var processId1 = runner.start(process, List.of());
    runner.start(process, List.of());
    var processId3 = runner.start(process, List.of());

    create(runner.status(processId3))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.QUEUED))
        .verifyComplete();

    create(runner.statuses())
        .assertNext(r -> {
          assertThat(r.size()).isEqualTo(3);
          assertThat(r.stream().map(TransferProcessStatus::phase))
              .containsExactlyInAnyOrder(Phase.RUNNING, Phase.RUNNING, Phase.QUEUED);
        })
        .verifyComplete();

    create(
            Flux.interval(Duration.ofMillis(50))
                .flatMap(i -> runner.status(processId1))
                .takeUntil(s -> TransferProcessStatus.isCompleted(s.phase()))
                .take(Duration.ofSeconds(10))
                .last())
        .expectNextCount(1)
        .verifyComplete();

    create(runner.statuses())
        .assertNext(r -> {
          assertThat(r.size()).isEqualTo(3);
          assertThat(r.stream().map(TransferProcessStatus::phase))
              .containsExactlyInAnyOrder(Phase.RUNNING, Phase.COMPLETED, Phase.COMPLETED);
        })
        .verifyComplete();
  }

  @Test
  void ttl() throws InterruptedException {
    var config = new TransferProcessRunnerConfig(64, 64, 2, 4, Duration.ofMillis(100));
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));
    var runner = new DefaultTransferProcessRunner(new ObjectMapper(), config);
    runner.start(process, List.of());
    runner.start(process, List.of());

    create(runner.statuses()).assertNext(r -> assertThat(r.size()).isEqualTo(2)).verifyComplete();

    sleep(110L); // wait TTL seconds for process 1 and 2 to be removed

    create(runner.statuses()).assertNext(r -> assertThat(r.size()).isEqualTo(0)).verifyComplete();
  }

  @Test
  void errorInDataSelectorSkipsBundleAndContinues() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT, PATIENT_2),
            errorOnSecond(new Bundle()),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId)).assertNext(this::completedWithErrors).verifyComplete();
  }

  private static DataSelector errorOnSecond(Bundle bundle) {
    var first = new AtomicBoolean(true);
    return p ->
        first.getAndSet(false)
            ? Flux.error(new RuntimeException("Cannot select data"))
            : Flux.just(bundle).map(b -> new ConsentedPatientBundle(b, p));
  }

  private void completedWithErrors(TransferProcessStatus r) {
    assertThat(r.sentBundles()).isEqualTo(1);
    assertThat(r.skippedBundles()).isEqualTo(1);
    assertThat(r.phase()).isEqualTo(Phase.COMPLETED_WITH_ERROR);
  }

  @Test
  void errorInDeidentificatorSkipsBundleAndContinues() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT, PATIENT_2),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            errorOnSecond(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId)).assertNext(this::completedWithErrors).verifyComplete();
  }

  private static Deidentificator errorOnSecond(TransportBundle bundle) {
    var first = new AtomicBoolean(true);
    return b ->
        first.getAndSet(false)
            ? just(bundle)
            : Mono.error(new RuntimeException("Cannot deidentify bundle"));
  }

  @Test
  void errorInBundleSenderSkipsBundleAndContinues() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT, PATIENT_2),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            errorOnSecond(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId)).assertNext(this::completedWithErrors).verifyComplete();
  }

  private static BundleSender errorOnSecond(Result result) {
    var first = new AtomicBoolean(true);
    return b ->
        first.getAndSet(false)
            ? just(result)
            : Mono.error(new RuntimeException("Cannot send bundle"));
  }

  private static DataSelector failOnSecondCall(Bundle bundle) {
    var counter = new AtomicInteger(0);
    return p ->
        counter.incrementAndGet() == 2
            ? Flux.error(new RuntimeException("Cannot select data"))
            : Flux.just(bundle).map(b -> new ConsentedPatientBundle(b, p));
  }

  private static Deidentificator failOnSecondCall(TransportBundle bundle) {
    var counter = new AtomicInteger(0);
    return p ->
        counter.incrementAndGet() == 2
            ? Mono.error(new RuntimeException("Cannot deidentify bundle"))
            : just(bundle);
  }

  private static BundleSender failOnSecondCall(Result result) {
    var counter = new AtomicInteger(0);
    return p ->
        counter.incrementAndGet() == 2
            ? Mono.error(new RuntimeException("Cannot send bundle"))
            : just(result);
  }

  @Test
  void errorInDataSelectorRecordsFailedPatient() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT, PATIENT_2, PATIENT_3),
            failOnSecondCall(new Bundle()),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED_WITH_ERROR);
          assertThat(r.sentBundles()).isEqualTo(2);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors -> {
          assertThat(errors).hasSize(1);
          assertThat(errors.getFirst().patientIdentifier()).isEqualTo(PATIENT_IDENTIFIER_2);
          assertThat(errors.getFirst().step()).isEqualTo(Step.SELECT_DATA);
          assertThat(errors.getFirst().errorMessage()).isEqualTo("Cannot select data");
        })
        .verifyComplete();
  }

  @Test
  void errorInDeidentificatorRecordsFailedPatient() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT, PATIENT_2, PATIENT_3),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            failOnSecondCall(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED_WITH_ERROR);
          assertThat(r.sentBundles()).isEqualTo(2);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors -> {
          assertThat(errors).hasSize(1);
          assertThat(errors.getFirst().step()).isEqualTo(Step.DEIDENTIFY);
          assertThat(errors.getFirst().errorMessage()).isEqualTo("Cannot deidentify bundle");
        })
        .verifyComplete();
  }

  @Test
  void errorInBundleSenderRecordsFailedPatient() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT, PATIENT_2, PATIENT_3),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            failOnSecondCall(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.status(processId))
        .assertNext(r -> {
          assertThat(r.phase()).isEqualTo(Phase.COMPLETED_WITH_ERROR);
          assertThat(r.sentBundles()).isEqualTo(2);
        })
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors -> {
          assertThat(errors).hasSize(1);
          assertThat(errors.getFirst().step()).isEqualTo(Step.SEND_BUNDLE);
          assertThat(errors.getFirst().errorMessage()).isEqualTo("Cannot send bundle");
        })
        .verifyComplete();
  }

  @Test
  void failedPatientNamesMessagesOfCauseChain() {
    var cause = new IllegalStateException("Connection refused: hds:8080");
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> Flux.error(new RuntimeException("Retries exhausted: 3/3", cause)),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.failedPatients(processId))
        .assertNext(errors ->
            assertThat(errors)
                .extracting(PatientError::errorMessage)
                .containsExactly("Retries exhausted: 3/3; caused by: Connection refused: hds:8080"))
        .verifyComplete();
  }

  @Test
  void successfulTransferHasNoFailedPatients() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    create(runner.status(processId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.COMPLETED))
        .verifyComplete();
    create(runner.failedPatients(processId))
        .assertNext(errors -> assertThat(errors).isEmpty())
        .verifyComplete();
  }

  @Test
  void failedPatientsForUnknownProcessIdErrors() {
    create(runner.failedPatients("unknown"))
        .expectErrorMatches(e ->
            e instanceof IllegalStateException
                && e.getMessage().contains("No transfer process with processId"))
        .verify();
  }

  @Test
  void failedPatientsForQueuedProcessIsEmpty() {
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), PATIENT))),
            b ->
                just(new TransportBundle(new Bundle(), "transferId"))
                    .delayElement(Duration.ofMillis(100)),
            b -> just(new Result()));

    runner.start(process, List.of());
    runner.start(process, List.of());
    var queuedId = runner.start(process, List.of());

    create(runner.failedPatients(queuedId))
        .assertNext(errors -> assertThat(errors).isEmpty())
        .verifyComplete();
  }

  @Test
  void manyFailuresAreAllRecorded() {
    int n = 5_000;
    var patients =
        IntStream.range(0, n)
            .mapToObj(i -> new ConsentedPatient("patient-" + i, "system"))
            .toList();
    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> fromIterable(patients).map(Consented::new),
            p -> Flux.error(new RuntimeException("Cannot select data")),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> just(new Result()));

    var processId = runner.start(process, List.of());
    waitForCompletion(processId);

    create(runner.failedPatients(processId))
        .assertNext(errors -> {
          assertThat(errors).hasSize(n);
          assertThat(errors).allMatch(e -> e.step() == Step.SELECT_DATA);
          assertThat(errors).allMatch(e -> "Cannot select data".equals(e.errorMessage()));
        })
        .verifyComplete();
  }

  @Test
  void patientErrorIsLoggedByTypeNotMessage() {
    var event = runWithLogLevel(Level.DEBUG);
    assertThat(event.getThrowableProxy()).isNull();
    assertThat(event.getFormattedMessage())
        .contains("RuntimeException")
        .doesNotContain("Cannot select data");
  }

  @Test
  void stackTraceOfPatientErrorIsLoggedOnlyAtTrace() {
    var events =
        recordRunnerLog(
            Level.TRACE,
            () -> waitForCompletion(runner.start(failingDataSelectorProcess(), List.of())));

    assertThat(stackTraces(events)).contains("Cannot select data");
  }

  private ILoggingEvent runWithLogLevel(Level level) {
    var events =
        recordRunnerLog(
            level, () -> waitForCompletion(runner.start(failingDataSelectorProcess(), List.of())));
    return firstErrorContaining(events, "Failed to");
  }

  private static ILoggingEvent firstErrorContaining(List<ILoggingEvent> events, String needle) {
    var errorEvents =
        events.stream()
            .filter(e -> e.getLevel() == Level.ERROR)
            .filter(e -> e.getFormattedMessage().contains(needle))
            .toList();
    assertThat(errorEvents).isNotEmpty();
    return errorEvents.getFirst();
  }

  private TransferProcessDefinition failingDataSelectorProcess() {
    return new TransferProcessDefinition(
        "test",
        rawConfig,
        pids -> consented(PATIENT),
        p -> Flux.error(new RuntimeException("Cannot select data")),
        b -> just(new TransportBundle(new Bundle(), "transferId")),
        b -> just(new Result()));
  }

  @Test
  void sendConcurrencyIsRespected() {
    int patientCount = 10;
    int maxSend = 2;

    var cfg = new TransferProcessRunnerConfig(8, maxSend, 1, 4, Duration.ofSeconds(10));
    var boundedRunner = new DefaultTransferProcessRunner(new ObjectMapper(), cfg);

    var inFlight = new AtomicInteger(0);
    var peakInFlight = new AtomicInteger(0);

    var patients =
        IntStream.range(0, patientCount)
            .mapToObj(i -> new ConsentedPatient("patient-" + i, "system"))
            .toList();

    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> fromIterable(patients).map(Consented::new),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> {
              int current = inFlight.incrementAndGet();
              peakInFlight.updateAndGet(peak -> Math.max(peak, current));
              // Decrement in doOnNext so the count drops before flatMap sees the
              // completion signal and opens the next slot — avoids a off-by-one
              // in the peak measurement.
              return Mono.just(new Result())
                  .delayElement(Duration.ofMillis(20))
                  .doOnNext(r -> inFlight.decrementAndGet());
            });

    var processId = boundedRunner.start(process, List.of());
    waitForCompletion(boundedRunner, processId);

    assertThat(peakInFlight.get()).isLessThanOrEqualTo(maxSend);
  }

  @Test
  void serializedConcurrencyTransfersEveryPatient() {
    int patientCount = 5;

    var cfg = new TransferProcessRunnerConfig(1, 1, 1, 4, Duration.ofSeconds(10));
    var serializedRunner = new DefaultTransferProcessRunner(new ObjectMapper(), cfg);

    var inFlight = new AtomicInteger(0);
    var peakInFlight = new AtomicInteger(0);
    var sent = new AtomicInteger(0);

    var patients =
        IntStream.range(0, patientCount)
            .mapToObj(i -> new ConsentedPatient("patient-" + i, "system"))
            .toList();

    var process =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> fromIterable(patients).map(Consented::new),
            p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
            b -> just(new TransportBundle(new Bundle(), "transferId")),
            b -> {
              int current = inFlight.incrementAndGet();
              peakInFlight.updateAndGet(peak -> Math.max(peak, current));
              return Mono.just(new Result())
                  .delayElement(Duration.ofMillis(20))
                  .doOnNext(r -> {
                    sent.incrementAndGet();
                    inFlight.decrementAndGet();
                  });
            });

    var processId = serializedRunner.start(process, List.of());
    waitForCompletion(serializedRunner, processId);

    assertThat(sent.get()).isEqualTo(patientCount);
    assertThat(peakInFlight.get()).isEqualTo(1);
  }

  @Test
  void completedProcessFreesItsSlot() {
    var cfg = new TransferProcessRunnerConfig(64, 64, 1, 4, Duration.ofSeconds(10));
    var singleSlotRunner = new DefaultTransferProcessRunner(new ObjectMapper(), cfg);

    var firstId = singleSlotRunner.start(fastProcess(), List.of());
    waitForCompletion(singleSlotRunner, firstId);

    var secondId = singleSlotRunner.start(fastProcess(), List.of());
    waitForCompletion(singleSlotRunner, secondId);

    create(singleSlotRunner.status(secondId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.COMPLETED))
        .verifyComplete();
  }

  @Test
  void fatalProcessDequeuesTheNextProcess() {
    var cfg = new TransferProcessRunnerConfig(64, 64, 1, 4, Duration.ofSeconds(10));
    var singleSlotRunner = new DefaultTransferProcessRunner(new ObjectMapper(), cfg);

    var gate = new CompletableFuture<Void>();
    var fatalProcess =
        new TransferProcessDefinition(
            "test",
            rawConfig,
            pids -> consented(PATIENT),
            p -> gatedBy(gate, new ConsentedPatientBundle(new Bundle(), p)),
            b -> {
              throw new RuntimeException("Deidentificator boom");
            },
            b -> just(new Result()));

    var fatalId = singleSlotRunner.start(fatalProcess, List.of());
    var queuedId = singleSlotRunner.start(fastProcess(), List.of());

    create(singleSlotRunner.status(queuedId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.QUEUED))
        .verifyComplete();

    gate.complete(null);

    waitForCompletion(singleSlotRunner, fatalId);
    waitForCompletion(singleSlotRunner, queuedId);

    create(singleSlotRunner.status(fatalId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.FATAL))
        .verifyComplete();
    create(singleSlotRunner.status(queuedId))
        .assertNext(r -> assertThat(r.phase()).isEqualTo(Phase.COMPLETED))
        .verifyComplete();
  }

  @Test
  void statusOfQueuedProcessIdentifiesThatProcess() {
    var cfg = new TransferProcessRunnerConfig(64, 64, 1, 4, Duration.ofSeconds(10));
    var singleSlotRunner = new DefaultTransferProcessRunner(new ObjectMapper(), cfg);

    var gate = new CompletableFuture<Void>();
    var runningId = singleSlotRunner.start(gatedProcess(gate), List.of());
    var firstQueuedId = singleSlotRunner.start(fastProcess(), List.of());
    var secondQueuedId = singleSlotRunner.start(fastProcess(), List.of());

    create(singleSlotRunner.status(secondQueuedId))
        .assertNext(r -> assertThat(r.processId()).isEqualTo(secondQueuedId))
        .verifyComplete();
    create(singleSlotRunner.status(firstQueuedId))
        .assertNext(r -> assertThat(r.processId()).isEqualTo(firstQueuedId))
        .verifyComplete();

    gate.complete(null);
    waitForCompletion(singleSlotRunner, runningId);
    waitForCompletion(singleSlotRunner, secondQueuedId);
  }

  @Test
  void startingAProcessRemovesProcessesOlderThanTheTtl() {
    var cfg = new TransferProcessRunnerConfig(64, 64, 2, 4, Duration.ZERO);
    var shortTtlRunner = new DefaultTransferProcessRunner(new ObjectMapper(), cfg);

    var expiredId = shortTtlRunner.start(fastProcess(), List.of());
    waitForCompletion(shortTtlRunner, expiredId);

    shortTtlRunner.start(fastProcess(), List.of());

    create(shortTtlRunner.status(expiredId))
        .expectErrorMatches(e ->
            e instanceof IllegalStateException
                && e.getMessage().contains("No transfer process with processId"))
        .verify();
  }

  @Test
  void completingAProcessWithAnEmptyQueueReportsNoError() {
    var events =
        recordRunnerLog(
            Level.ERROR, () -> waitForCompletion(runner.start(fastProcess(), List.of())));

    assertThat(events).isEmpty();
  }

  private List<ILoggingEvent> recordRunnerLog(Level level, Runnable action) {
    return recordLog(DefaultTransferProcessRunner.class, level, action);
  }

  private TransferProcessDefinition fastProcess() {
    return new TransferProcessDefinition(
        "test",
        rawConfig,
        pids -> consented(PATIENT),
        p -> fromIterable(List.of(new ConsentedPatientBundle(new Bundle(), p))),
        b -> just(new TransportBundle(new Bundle(), "transferId")),
        b -> just(new Result()));
  }

  /** A process that stays RUNNING until the test opens the gate, so no assertion races a timer. */
  private TransferProcessDefinition gatedProcess(CompletableFuture<Void> gate) {
    return new TransferProcessDefinition(
        "test",
        rawConfig,
        pids -> consented(PATIENT),
        p -> gatedBy(gate, new ConsentedPatientBundle(new Bundle(), p)),
        b -> just(new TransportBundle(new Bundle(), "transferId")),
        b -> just(new Result()));
  }

  private static <T> Flux<T> gatedBy(CompletableFuture<Void> gate, T value) {
    return Flux.just(value).delayUntil(v -> Mono.fromFuture(gate));
  }

  private void waitForCompletion(String processId) {
    waitForCompletion(runner, processId);
  }

  private void waitForCompletion(DefaultTransferProcessRunner r, String processId) {
    Flux.interval(Duration.ofMillis(10))
        .flatMap(i -> r.status(processId))
        .takeUntil(s -> TransferProcessStatus.isCompleted(s.phase()))
        .take(Duration.ofSeconds(5))
        .last()
        .as(StepVerifier::create)
        .expectNextCount(1)
        .verifyComplete();
  }

  private static Flux<CohortEntry> consented(ConsentedPatient... patients) {
    return Flux.just(patients).map(Consented::new);
  }
}
