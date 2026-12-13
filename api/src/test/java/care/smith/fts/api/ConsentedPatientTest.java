package care.smith.fts.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Slf4j
class ConsentedPatientTest {

  @Test
  void nullPatientIdentifierSystemThrows() {
    assertThatNullPointerException()
        .isThrownBy(() -> new ConsentedPatient("patient-122522", null))
        .withMessageContaining("patientIdentifierSystem");
  }

  @Test
  void emptyConsentYieldsEmptyMaxPeriod() {
    ConsentedPatient patient = new ConsentedPatient("patient-122522", "http://fts.smith.care");
    assertThat(patient.maxConsentedPeriod()).isEmpty();
  }

  @Test
  void put() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    consentedPolicies.put("a", period);
    assertThat(consentedPolicies.hasPolicy("a")).isTrue();
    assertThat(consentedPolicies.getPeriods("a")).containsExactly(period);
  }

  @Test
  void hasPolicyIsFalseForAbsentPolicy() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put(
        "a", Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00"));
    assertThat(consentedPolicies.hasPolicy("absent")).isFalse();
  }

  @Test
  void hasAll() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    consentedPolicies.put("a", period);
    consentedPolicies.put("b", period);
    assertThat(consentedPolicies.hasAllPolicies(Set.of())).isTrue();
    assertThat(consentedPolicies.hasAllPolicies(Set.of("a"))).isTrue();
    assertThat(consentedPolicies.hasAllPolicies(Set.of("b"))).isTrue();
    assertThat(consentedPolicies.hasAllPolicies(Set.of("a", "b"))).isTrue();
    assertThat(consentedPolicies.hasAllPolicies(Set.of("a", "b", "c"))).isFalse();
  }

  @Test
  void policyNames() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    consentedPolicies.put("a", period);
    consentedPolicies.put("b", period);
    assertThat(consentedPolicies.policyNames()).isEqualTo(Set.of("a", "b"));
  }

  @Test
  void reasonableToString() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    consentedPolicies.put("a", period);
    assertThat(consentedPolicies.toString()).contains("a").contains("1234-03-01T00:00");
  }

  @Test
  void mergeConsentedPolicies() {
    ConsentedPatient.ConsentedPolicies consentedPolicies1 =
        new ConsentedPatient.ConsentedPolicies();
    Period period1 = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-02T00:00:00+00:00");
    consentedPolicies1.put("a", period1);
    ConsentedPatient.ConsentedPolicies consentedPolicies2 =
        new ConsentedPatient.ConsentedPolicies();
    Period period2 = Period.parse("1234-04-01T00:00:00+00:00", "1234-04-02T00:00:00+00:00");
    consentedPolicies2.put("a", period2);
    consentedPolicies1.merge(consentedPolicies2);
    assertThat(consentedPolicies1.numberOfPolicies()).isEqualTo(1);
    assertThat(consentedPolicies1.hasPolicy("a")).isTrue();
  }

  @Test
  void getMaxPermittedPeriodWithOnePolicy() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period1 = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    Period period2 = Period.parse("1234-03-05T00:00:00+00:00", "1234-03-06T00:00:00+00:00");
    consentedPolicies.put("a", period1);
    consentedPolicies.put("a", period2);
    assertThat(consentedPolicies.maxConsentedPeriod())
        .isEqualTo(
            Optional.of(Period.parse("1234-03-01T00:00:00+00:00", "1234-03-06T00:00:00+00:00")));
  }

  @Test
  void getMaxPermittedPeriodWithTwoPoliciesWithNonOverlappingPeriods() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period1 = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    Period period2 = Period.parse("1234-03-05T00:00:00+00:00", "1234-03-06T00:00:00+00:00");
    consentedPolicies.put("a", period1);
    consentedPolicies.put("b", period2);
    assertThat(consentedPolicies.maxConsentedPeriod()).isEqualTo(Optional.empty());
  }

  @Test
  void getMaxPermittedPeriodWithTwoPoliciesWithOverlappingPeriods() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period periodA1 = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    Period periodA2 = Period.parse("1234-03-05T00:00:00+00:00", "1234-03-06T00:00:00+00:00");
    consentedPolicies.put("a", periodA1);
    consentedPolicies.put("a", periodA2);
    Period periodB1 = Period.parse("1234-03-02T00:00:00+00:00", "1234-03-06T00:00:00+00:00");
    Period periodB2 = Period.parse("1234-03-08T00:00:00+00:00", "1234-03-12T00:00:00+00:00");
    consentedPolicies.put("b", periodB1);
    consentedPolicies.put("b", periodB2);

    assertThat(consentedPolicies.maxConsentedPeriod())
        .isEqualTo(
            Optional.of(Period.parse("1234-03-02T00:00:00+00:00", "1234-03-06T00:00:00+00:00")));
  }

  /**
   * A zero-length intersection of the policy periods is no consent, because {@code
   * EverythingDataSelector.withConsent} then has no period to select data for.
   */
  @Test
  void getMaxPermittedPeriodWithTwoPoliciesThatOnlyTouch() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put(
        "a", Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00"));
    consentedPolicies.put(
        "b", Period.parse("1234-03-03T00:00:00+00:00", "1234-03-05T00:00:00+00:00"));
    assertThat(consentedPolicies.maxConsentedPeriod()).isEmpty();
  }

  /** Policies touching at the same instant in different zones overlap for zero length, too. */
  @Test
  void getMaxPermittedPeriodWithTwoPoliciesThatOnlyTouchInDifferentZones() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put(
        "a", Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T10:00:00+02:00"));
    consentedPolicies.put(
        "b", Period.parse("1234-03-03T08:00:00+00:00", "1234-03-05T00:00:00+00:00"));
    assertThat(consentedPolicies.maxConsentedPeriod()).isEmpty();
  }

  @Test
  void openEndedPolicyYieldsOpenEndedMaxPeriod() {
    var consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    var period = Period.parseOpenEnded("1234-03-01T00:00:00+00:00");
    consentedPolicies.put("a", period);

    assertThat(consentedPolicies.maxConsentedPeriod()).contains(period);
  }

  @Test
  void openEndedPeriodOutlastsBoundedPeriodOfSamePolicy() {
    var consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put(
        "a", Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00"));
    consentedPolicies.put("a", Period.parseOpenEnded("1234-03-05T00:00:00+00:00"));

    assertThat(consentedPolicies.maxConsentedPeriod())
        .contains(Period.parseOpenEnded("1234-03-01T00:00:00+00:00"));
  }

  @Test
  void boundedPolicyLimitsOpenEndedPolicy() {
    var consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put("a", Period.parseOpenEnded("1234-03-01T00:00:00+00:00"));
    consentedPolicies.put(
        "b", Period.parse("1234-03-02T00:00:00+00:00", "1234-03-06T00:00:00+00:00"));

    assertThat(consentedPolicies.maxConsentedPeriod())
        .contains(Period.parse("1234-03-02T00:00:00+00:00", "1234-03-06T00:00:00+00:00"));
  }

  @Test
  void boundedPolicyEndingBeforeOpenEndedPolicyStartsYieldsNoPeriod() {
    var consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put("a", Period.parseOpenEnded("1234-03-05T00:00:00+00:00"));
    consentedPolicies.put(
        "b", Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00"));

    assertThat(consentedPolicies.maxConsentedPeriod()).isEmpty();
  }

  @Test
  void mergeKeepsThePoliciesOfBothSets() {
    ConsentedPatient.ConsentedPolicies consentedPolicies1 =
        new ConsentedPatient.ConsentedPolicies();
    consentedPolicies1.put(
        "a", Period.parse("1234-03-01T00:00:00+00:00", "1234-03-02T00:00:00+00:00"));
    ConsentedPatient.ConsentedPolicies consentedPolicies2 =
        new ConsentedPatient.ConsentedPolicies();
    consentedPolicies2.put(
        "b", Period.parse("1234-04-01T00:00:00+00:00", "1234-04-02T00:00:00+00:00"));

    consentedPolicies1.merge(consentedPolicies2);

    assertThat(consentedPolicies1.policyNames()).containsExactlyInAnyOrder("a", "b");
  }

  @Test
  void patientMaxConsentedPeriodIsThePeriodOfItsPolicy() {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    Period period = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    consentedPolicies.put("a", period);
    ConsentedPatient patient =
        new ConsentedPatient("patient-122522", "http://fts.smith.care", consentedPolicies);

    assertThat(patient.maxConsentedPeriod()).contains(period);
  }

  private static ConsentedPatient.ConsentedPolicies policiesOf(String policy, Period... periods) {
    var policies = new ConsentedPatient.ConsentedPolicies();
    for (var period : periods) {
      policies.put(policy, period);
    }
    return policies;
  }

  @Test
  void coversIntervalInsideConsentedPeriod() {
    var policies = policiesOf("a", Period.parse("2020-01-01", "2020-12-31"));

    assertThat(policies.covers(Period.parse("2020-03-01", "2020-03-02"))).isTrue();
  }

  @Test
  void coversIsFalseForIntervalStartingBeforeConsentedPeriod() {
    var policies = policiesOf("a", Period.parse("2020-01-01", "2020-12-31"));

    assertThat(policies.covers(Period.parse("2019-12-31", "2020-03-01"))).isFalse();
  }

  @Test
  void coversIsFalseForIntervalEndingAfterConsentedPeriod() {
    var policies = policiesOf("a", Period.parse("2020-01-01", "2020-12-31"));

    assertThat(policies.covers(Period.parse("2020-03-01", "2021-01-01"))).isFalse();
  }

  @Test
  void coversIncludesTheBoundsOfTheConsentedPeriod() {
    var period = Period.parse("2020-01-01T00:00:00+00:00", "2020-12-31T00:00:00+00:00");
    var policies = policiesOf("a", period);

    assertThat(policies.covers(period)).isTrue();
  }

  @Test
  void coversComparesInstantsAcrossZones() {
    var policies =
        policiesOf("a", Period.parse("2020-01-01T00:00:00+00:00", "2020-01-02T00:00:00+00:00"));

    assertThat(
            policies.covers(Period.parse("2020-01-01T01:00:00+01:00", "2020-01-02T01:00:00+01:00")))
        .isTrue();
  }

  @Test
  void coversIsFalseForOpenEndedIntervalAndBoundedConsent() {
    var policies = policiesOf("a", Period.parse("2020-01-01", "2020-12-31"));

    assertThat(policies.covers(Period.parseOpenEnded("2020-03-01"))).isFalse();
  }

  @Test
  void coversIsTrueForOpenEndedIntervalAndOpenEndedConsent() {
    var policies = policiesOf("a", Period.parseOpenEnded("2020-01-01"));

    assertThat(policies.covers(Period.parseOpenEnded("2020-03-01"))).isTrue();
  }

  @Test
  void coversIsFalseForOpenEndedIntervalStartingBeforeOpenEndedConsent() {
    var policies = policiesOf("a", Period.parseOpenEnded("2020-01-01"));

    assertThat(policies.covers(Period.parseOpenEnded("2019-03-01"))).isFalse();
  }

  @Test
  void coversIsTrueForBoundedIntervalAndOpenEndedConsent() {
    var policies = policiesOf("a", Period.parseOpenEnded("2020-01-01"));

    assertThat(policies.covers(Period.parse("2030-03-01", "2030-03-02"))).isTrue();
  }

  @Test
  void coversRequiresEveryPolicy() {
    var policies = policiesOf("a", Period.parse("2020-01-01", "2020-12-31"));
    policies.put("b", Period.parse("2020-06-01", "2020-12-31"));

    assertThat(policies.covers(Period.parse("2020-07-01", "2020-07-02"))).isTrue();
    assertThat(policies.covers(Period.parse("2020-03-01", "2020-03-02"))).isFalse();
  }

  @Test
  void coversIsTrueIfAnyPeriodOfAPolicyContainsTheInterval() {
    var policies =
        policiesOf(
            "a",
            Period.parse("2020-01-01", "2020-01-31"),
            Period.parse("2020-06-01", "2020-06-30"));

    assertThat(policies.covers(Period.parse("2020-06-10", "2020-06-11"))).isTrue();
  }

  @Test
  void coversDoesNotMergeAdjacentPeriods() {
    var policies =
        policiesOf(
            "a",
            Period.parse("2020-01-01", "2020-01-31"),
            Period.parse("2020-02-01", "2020-02-29"));

    assertThat(policies.covers(Period.parse("2020-01-31", "2020-02-01"))).isFalse();
  }

  @Test
  void coversIsFalseWithoutPolicies() {
    assertThat(new ConsentedPatient.ConsentedPolicies().covers(Period.parse("2020", "2020")))
        .isFalse();
  }

  @Test
  void deAndSerializationUsingObjectMapper() throws JacksonException {
    ConsentedPatient.ConsentedPolicies consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    ObjectMapper om = new ObjectMapper();

    Period period = Period.parse("1234-03-01T00:00:00+00:00", "1234-03-03T00:00:00+00:00");
    consentedPolicies.put("a", period);
    ConsentedPatient consentedPatient =
        new ConsentedPatient("patient", "http://fts.smith.care", consentedPolicies);

    String des = om.writeValueAsString(consentedPatient);
    ConsentedPatient ser = om.readValue(des, ConsentedPatient.class);
    assertThat(ser).isEqualTo(consentedPatient);
  }

  @Test
  void deAndSerializationOfOpenEndedPeriod() throws JacksonException {
    var consentedPolicies = new ConsentedPatient.ConsentedPolicies();
    consentedPolicies.put("a", Period.parseOpenEnded("1234-03-01T00:00:00+00:00"));
    var consentedPatient =
        new ConsentedPatient("patient", "http://fts.smith.care", consentedPolicies);
    var om = new ObjectMapper();

    var ser = om.readValue(om.writeValueAsString(consentedPatient), ConsentedPatient.class);

    assertThat(ser).isEqualTo(consentedPatient);
  }
}
