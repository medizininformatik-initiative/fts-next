package care.smith.fts.cda.impl;

import static care.smith.fts.test.MockServerUtil.APPLICATION_FHIR_JSON;
import static care.smith.fts.test.MockServerUtil.clientConfig;
import static care.smith.fts.test.MockServerUtil.fhirResponse;
import static care.smith.fts.util.MediaTypes.APPLICATION_FHIR_JSON_VALUE;
import static care.smith.fts.util.fhir.FhirUtils.toBundle;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.google.common.net.HttpHeaders.ACCEPT;
import static java.time.format.DateTimeFormatter.ISO_LOCAL_DATE;
import static org.assertj.core.api.Assertions.assertThat;
import static reactor.test.StepVerifier.create;

import care.smith.fts.api.ConsentedPatient;
import care.smith.fts.api.ConsentedPatient.ConsentedPolicies;
import care.smith.fts.api.ConsentedPatientBundle;
import care.smith.fts.api.Period;
import care.smith.fts.api.cda.DataSelector;
import care.smith.fts.cda.ClinicalDomainAgent;
import care.smith.fts.cda.services.PatientIdResolver;
import care.smith.fts.test.connection_scenario.AbstractConnectionScenarioIT;
import care.smith.fts.util.DefaultRetryStrategy;
import care.smith.fts.util.WebClientFactory;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Slf4j
@SpringBootTest(classes = ClinicalDomainAgent.class)
@WireMockTest
class EverythingDataSelectorIT extends AbstractConnectionScenarioIT {

  private static WireMock wireMock;
  private static WireMockRuntimeInfo wireMockRuntime;
  private static final String PATIENT_IDENTIFIER = "patient-112348";
  private static final int PAGE_SIZE = 500;
  private static final PatientIdResolver pidResolver =
      patient -> Mono.just(new IdType("Patient", patient.identifier()));

  private static EverythingDataSelector dataSelector;
  private static WebClient client;
  private static MeterRegistry meterRegistry;
  private static ConsentedPatient consentedPatient;

  @BeforeEach
  void setUp(
      WireMockRuntimeInfo wireMockRuntime,
      @Autowired WebClientFactory clientFactory,
      @Autowired MeterRegistry meterRegistry) {
    EverythingDataSelectorIT.wireMockRuntime = wireMockRuntime;
    wireMock = wireMockRuntime.getWireMock();
    client = clientFactory.create(clientConfig(wireMockRuntime));
    var common = new DataSelector.Config(false);
    EverythingDataSelectorIT.meterRegistry = meterRegistry;
    dataSelector =
        new EverythingDataSelector(
            common, client, pidResolver, new DefaultRetryStrategy(meterRegistry), PAGE_SIZE);

    var consentedPolicies = new ConsentedPolicies();
    consentedPolicies.put("pol", Period.of(ZonedDateTime.now(), ZonedDateTime.now().plusYears(5)));
    consentedPatient = new ConsentedPatient(PATIENT_IDENTIFIER, "system", consentedPolicies);
  }

  private static MappingBuilder fhirStoreRequestWithoutConsent() {
    return get("/Patient/%s/$everything?_count=%s".formatted(PATIENT_IDENTIFIER, PAGE_SIZE))
        .withHeader(ACCEPT, equalTo(APPLICATION_FHIR_JSON));
  }

  private static MappingBuilder fhirStoreRequestWithConsent() {
    var period = consentedPatient.consentedPolicies().maxConsentedPeriod().get();
    var start = formatDate(period.start());
    var end = formatDate(period.end().orElseThrow());
    return get("/Patient/%s/$everything?_count=%s&start=%s&end=%s"
            .formatted(PATIENT_IDENTIFIER, PAGE_SIZE, start, end))
        .withHeader(ACCEPT, equalTo(APPLICATION_FHIR_JSON));
  }

  private static String formatDate(ZonedDateTime dateTime) {
    return dateTime.format(ISO_LOCAL_DATE.withZone(ZoneId.systemDefault()));
  }

  @Override
  protected TestStep<?> createTestStep() {
    return new TestStep<ConsentedPatientBundle>() {
      @Override
      public MappingBuilder requestBuilder() {
        return EverythingDataSelectorIT.fhirStoreRequestWithConsent();
      }

      @Override
      public Flux<ConsentedPatientBundle> executeStep() {
        return dataSelector.select(consentedPatient);
      }

      @Override
      public String acceptedContentType() {
        return APPLICATION_FHIR_JSON_VALUE;
      }
    };
  }

  @Test
  void noConsentErrors() {
    create(dataSelector.select(new ConsentedPatient(PATIENT_IDENTIFIER, "system")))
        .expectErrorSatisfies(e ->
            assertThat(e)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ignoreConsent"))
        .verify();
  }

  @Test
  void noConsentSucceedsIfConsentIgnored() {
    DataSelector.Config common = new DataSelector.Config(true);
    var dataSelector =
        new EverythingDataSelector(
            common, client, pidResolver, new DefaultRetryStrategy(meterRegistry), 500);

    wireMock.register(fhirStoreRequestWithoutConsent().willReturn(fhirResponse(new Bundle())));

    create(dataSelector.select(consentedPatient))
        .assertNext(
            b -> assertThat(b.consentedPatient().identifier()).isEqualTo(PATIENT_IDENTIFIER))
        .verifyComplete();
  }

  @Test
  void selectionSucceeds() {
    wireMock.register(
        fhirStoreRequestWithConsent()
            .willReturn(fhirResponse(bundleOf(new Patient().setActive(true)))));

    create(dataSelector.select(consentedPatient)).expectNextCount(1).verifyComplete();
  }

  @Test
  void openEndedConsentRequestsWithoutEnd() {
    var start = ZonedDateTime.now();
    var consentedPolicies = new ConsentedPolicies();
    consentedPolicies.put("pol", Period.openEnded(start));
    var patient = new ConsentedPatient(PATIENT_IDENTIFIER, "system", consentedPolicies);
    wireMock.register(
        get("/Patient/%s/$everything?_count=%s&start=%s"
                .formatted(PATIENT_IDENTIFIER, PAGE_SIZE, formatDate(start)))
            .withHeader(ACCEPT, equalTo(APPLICATION_FHIR_JSON))
            .willReturn(fhirResponse(bundleOf(new Patient().setActive(true)))));

    create(dataSelector.select(patient)).expectNextCount(1).verifyComplete();
  }

  private static Observation observationAt(String id, String date) {
    var observation = new Observation().setEffective(new DateTimeType(date));
    observation.setId(id);
    return observation;
  }

  private static Bundle bundleOf(Resource... resources) {
    return Stream.of(resources).collect(toBundle());
  }

  private static ConsentedPatient patientConsentedIn2020() {
    var consentedPolicies = new ConsentedPolicies();
    consentedPolicies.put("pol", Period.parse("2020-01-01", "2020-12-31"));
    return new ConsentedPatient(PATIENT_IDENTIFIER, "system", consentedPolicies);
  }

  private static List<String> resourceIds(ConsentedPatientBundle bundle) {
    return bundle.bundle().getEntry().stream()
        .map(e -> e.getResource().getIdElement().getIdPart())
        .toList();
  }

  @Test
  void resourceOutsideConsentIsNotSelected() {
    var patient = patientConsentedIn2020();
    consentedPatient = patient;
    var inside = observationAt("inside", "2020-06-01");
    var outside = observationAt("outside", "2022-06-01");
    wireMock.register(
        fhirStoreRequestWithConsent().willReturn(fhirResponse(bundleOf(inside, outside))));

    create(dataSelector.select(patient))
        .assertNext(b -> assertThat(resourceIds(b)).containsExactly("inside"))
        .verifyComplete();
  }

  @Test
  void resourceOutsideConsentIsSelectedIfConsentIsIgnored() {
    var common = new DataSelector.Config(true);
    var ignoringSelector =
        new EverythingDataSelector(
            common, client, pidResolver, new DefaultRetryStrategy(meterRegistry), PAGE_SIZE);
    var inside = observationAt("inside", "2020-06-01");
    var outside = observationAt("outside", "2022-06-01");
    wireMock.register(
        fhirStoreRequestWithoutConsent().willReturn(fhirResponse(bundleOf(inside, outside))));

    create(ignoringSelector.select(patientConsentedIn2020()))
        .assertNext(b -> assertThat(resourceIds(b)).containsExactly("inside", "outside"))
        .verifyComplete();
  }

  @Test
  void pagesWithoutCoveredResourcesAreNotSelected() {
    var patient = patientConsentedIn2020();
    consentedPatient = patient;
    var firstBundle = bundleOf(observationAt("inside", "2020-06-01"));
    firstBundle
        .addLink()
        .setRelation("next")
        .setUrl("http://localhost:" + wireMockRuntime.getHttpPort() + "/page2");
    var secondBundle = bundleOf(observationAt("outside", "2022-06-01"));
    wireMock.register(fhirStoreRequestWithConsent().willReturn(fhirResponse(firstBundle)));
    wireMock.register(get("/page2").willReturn(fhirResponse(secondBundle)));

    create(dataSelector.select(patient))
        .assertNext(b -> assertThat(resourceIds(b)).containsExactly("inside"))
        .verifyComplete();
  }

  @Test
  void selectionFollowsPagination() {
    var firstBundle = bundleOf(new Patient().setActive(true));
    firstBundle
        .addLink()
        .setRelation("next")
        .setUrl("http://localhost:" + wireMockRuntime.getHttpPort() + "/page2");
    var secondBundle = bundleOf(new Patient().setActive(true));

    wireMock.register(fhirStoreRequestWithConsent().willReturn(fhirResponse(firstBundle)));
    wireMock.register(get("/page2").willReturn(fhirResponse(secondBundle)));

    create(dataSelector.select(consentedPatient)).expectNextCount(2).verifyComplete();
  }
}
