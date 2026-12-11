package care.smith.fts.cda.impl.consent;

import static care.smith.fts.test.LogRecorder.messages;
import static care.smith.fts.test.LogRecorder.recordLog;
import static care.smith.fts.util.fhir.FhirUtils.resourceStream;
import static care.smith.fts.util.fhir.FhirUtils.toBundle;
import static org.assertj.core.api.Assertions.assertThat;

import care.smith.fts.api.ConsentedPatient.ConsentedPolicies;
import care.smith.fts.api.Period;
import ch.qos.logback.classic.Level;
import java.util.List;
import java.util.stream.Stream;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Bundle.BundleType;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.Medication;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.RelatedPerson;
import org.hl7.fhir.r4.model.Resource;
import org.junit.jupiter.api.Test;

class ConsentedPeriodFilterTest {

  private static final ConsentedPolicies POLICIES = consentFor2020();

  private final ConsentedPeriodFilter filter = new ConsentedPeriodFilter();

  private Bundle keepConsented(Bundle bundle, ConsentedPolicies policies) {
    return filter.keepConsented(bundle, policies);
  }

  private static ConsentedPolicies consentFor2020() {
    var policies = new ConsentedPolicies();
    policies.put("a", Period.parse("2020-01-01", "2020-12-31"));
    return policies;
  }

  private static Observation observationAt(String id, String date) {
    var observation = new Observation().setEffective(new DateTimeType(date));
    observation.setId(id);
    return observation;
  }

  private static Encounter encounterIn2019() {
    var encounter = new Encounter();
    encounter.getPeriod().setStartElement(new DateTimeType("2019-03-01"));
    encounter.getPeriod().setEndElement(new DateTimeType("2019-03-02"));
    return encounter;
  }

  private static Bundle bundleOf(Resource... resources) {
    return Stream.of(resources).collect(toBundle());
  }

  private static List<Resource> resourcesOf(Bundle bundle) {
    return resourceStream(bundle).toList();
  }

  @Test
  void keepsResourcesDatedOnTheBoundsOfTheConsentedPeriod() {
    var first = observationAt("first", "2020-01-01");
    var last = observationAt("last", "2020-12-31");

    var result = keepConsented(bundleOf(first, last), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(first, last);
  }

  @Test
  void dropsResourcesWithPartialDateReachingBeyondTheConsentedPeriod() {
    var policies = new ConsentedPolicies();
    policies.put("a", Period.parse("2020-01-01", "2020-12-15"));
    var january = observationAt("january", "2020-01");
    var december = observationAt("december", "2020-12");

    var result = keepConsented(bundleOf(january, december), policies);

    assertThat(resourcesOf(result)).containsExactly(january);
  }

  @Test
  void comparesDateTimesAsInstants() {
    var insideInUtc = observationAt("inside", "2021-01-01T01:00:00+14:00");
    var outsideInUtc = observationAt("outside", "2020-12-31T23:00:00-12:00");

    var result = keepConsented(bundleOf(insideInUtc, outsideInUtc), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(insideInUtc);
  }

  @Test
  void keepsIdAndMetaOfTheBundle() {
    var bundle = bundleOf();
    bundle.setId("page-1");
    bundle.getMeta().setVersionId("7");

    var result = keepConsented(bundle, POLICIES);

    assertThat(result.getIdElement().getIdPart()).isEqualTo("page-1");
    assertThat(result.getMeta().getVersionId()).isEqualTo("7");
    assertThat(result.getEntry()).isEmpty();
  }

  @Test
  void keepsThePatient() {
    var patient = new Patient();

    var result = keepConsented(bundleOf(patient), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(patient);
  }

  @Test
  void keepsTypesOutsideThePatientCompartment() {
    var medication = new Medication();

    var result = keepConsented(bundleOf(medication), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(medication);
  }

  @Test
  void keepsResourcesDatedInsideTheConsentedPeriod() {
    var inside = observationAt("inside", "2020-06-01");

    var result = keepConsented(bundleOf(inside), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(inside);
  }

  @Test
  void dropsResourcesDatedOutsideTheConsentedPeriod() {
    var inside = observationAt("inside", "2020-06-01");
    var before = observationAt("before", "2019-12-31");
    var after = observationAt("after", "2021-01-01");

    var result = keepConsented(bundleOf(before, inside, after), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(inside);
  }

  @Test
  void dropsResourcesOverlappingTheConsentedPeriodOnlyPartly() {
    var encounter = new Encounter();
    encounter.getPeriod().setStartElement(new DateTimeType("2020-12-30"));
    encounter.getPeriod().setEndElement(new DateTimeType("2021-01-02"));

    var result = keepConsented(bundleOf(encounter), POLICIES);

    assertThat(resourcesOf(result)).isEmpty();
  }

  @Test
  void keepsCompartmentTypesWithoutEntryInTheDateTable() {
    var relatedPerson = new RelatedPerson();

    var result = keepConsented(bundleOf(relatedPerson), POLICIES);

    assertThat(resourcesOf(result)).containsExactly(relatedPerson);
  }

  @Test
  void dropsDatedTypesWithoutDate() {
    var result = keepConsented(bundleOf(new Observation()), POLICIES);

    assertThat(resourcesOf(result)).isEmpty();
  }

  @Test
  void dropsEntriesWithoutResource() {
    var bundle = new Bundle();
    bundle.addEntry().setFullUrl("urn:uuid:1");

    var result = keepConsented(bundle, POLICIES);

    assertThat(result.getEntry()).isEmpty();
  }

  @Test
  void logsDroppedResourcesNotCoveredByConsentAtDebugByType() {
    var bundle =
        bundleOf(
            observationAt("o1", "2019-06-01"),
            observationAt("o2", "2021-06-01"),
            encounterIn2019());

    var events =
        recordLog(ConsentedPeriodFilter.class, Level.DEBUG, () -> keepConsented(bundle, POLICIES));

    assertThat(events)
        .singleElement()
        .satisfies(e -> assertThat(e.getLevel()).isEqualTo(Level.DEBUG));
    assertThat(messages(events).get(0)).contains("Observation=2", "Encounter=1");
  }

  @Test
  void warnsAboutDroppedResourcesWithoutReadableDateByType() {
    var bundle = bundleOf(new Observation(), observationAt("no-offset", "2020-06-01T08:00:00"));

    var events =
        recordLog(ConsentedPeriodFilter.class, Level.DEBUG, () -> keepConsented(bundle, POLICIES));

    assertThat(events)
        .singleElement()
        .satisfies(e -> assertThat(e.getLevel()).isEqualTo(Level.WARN));
    assertThat(messages(events).get(0))
        .contains("without a readable clinical date", "Observation=2");
  }

  @Test
  void warnsOnlyOnceAboutTheSameTypeWithoutReadableDate() {
    keepConsented(bundleOf(new Observation()), POLICIES);

    var events =
        recordLog(
            ConsentedPeriodFilter.class,
            Level.DEBUG,
            () -> keepConsented(bundleOf(new Observation()), POLICIES));

    assertThat(events)
        .singleElement()
        .satisfies(e -> assertThat(e.getLevel()).isEqualTo(Level.DEBUG));
    assertThat(messages(events).get(0)).contains("Observation=1");
  }

  @Test
  void remembersEveryNewTypeWithoutReadableDateOfAPage() {
    keepConsented(bundleOf(new Observation(), new Encounter()), POLICIES);

    var events =
        recordLog(
            ConsentedPeriodFilter.class,
            Level.DEBUG,
            () -> keepConsented(bundleOf(new Observation(), new Encounter()), POLICIES));

    assertThat(events)
        .singleElement()
        .satisfies(e -> assertThat(e.getLevel()).isEqualTo(Level.DEBUG));
  }

  @Test
  void warnsAboutDroppedEntriesWithoutResource() {
    var bundle = new Bundle();
    bundle.addEntry().setFullUrl("urn:uuid:1");

    var events =
        recordLog(ConsentedPeriodFilter.class, Level.DEBUG, () -> keepConsented(bundle, POLICIES));

    assertThat(events)
        .singleElement()
        .satisfies(e -> assertThat(e.getLevel()).isEqualTo(Level.WARN));
    assertThat(messages(events)).containsExactly("Dropped 1 bundle entries without resource");
  }

  @Test
  void logsNothingIfNothingIsDropped() {
    var bundle = bundleOf(new Patient(), observationAt("o1", "2020-06-01"), new Medication());

    var events =
        recordLog(ConsentedPeriodFilter.class, Level.DEBUG, () -> keepConsented(bundle, POLICIES));

    assertThat(events).isEmpty();
  }

  @Test
  void keepsTypeAndLinksOfTheBundle() {
    var bundle = bundleOf(observationAt("outside", "2021-06-01"));
    bundle.setType(BundleType.SEARCHSET);
    bundle.addLink().setRelation("next").setUrl("http://hds/next");

    var result = keepConsented(bundle, POLICIES);

    assertThat(result.getType()).isEqualTo(BundleType.SEARCHSET);
    assertThat(result.getLink("next").getUrl()).isEqualTo("http://hds/next");
    assertThat(result.getEntry()).isEmpty();
  }

  @Test
  void dropsEverythingWithoutConsent() {
    var result = keepConsented(bundleOf(observationAt("o", "2020-06-01")), new ConsentedPolicies());

    assertThat(resourcesOf(result)).isEmpty();
  }
}
