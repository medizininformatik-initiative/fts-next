package care.smith.fts.cda.impl.consent;

import static care.smith.fts.cda.impl.consent.ClinicalDates.clinicalDateOf;
import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.fhir.context.FhirContext;
import care.smith.fts.api.Period;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.hl7.fhir.exceptions.FHIRException;
import org.hl7.fhir.r4.model.Age;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.CodeType;
import org.hl7.fhir.r4.model.Condition;
import org.hl7.fhir.r4.model.DateTimeType;
import org.hl7.fhir.r4.model.Encounter;
import org.hl7.fhir.r4.model.InstantType;
import org.hl7.fhir.r4.model.Medication;
import org.hl7.fhir.r4.model.Observation;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Procedure;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.Specimen;
import org.hl7.fhir.r4.model.StringType;
import org.hl7.fhir.r4.model.Timing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class ClinicalDatesTest {

  private static final String DATE_TIME = "2020-03-01T10:00:00+01:00";

  @Test
  void observationEffectiveDateTimeIsAZeroLengthInterval() {
    var observation = new Observation().setEffective(new DateTimeType(DATE_TIME));

    assertThat(clinicalDateOf(observation)).contains(Period.parse(DATE_TIME, DATE_TIME));
  }

  @Test
  void partialDateIsWidenedToItsWholeMonth() {
    var observation = new Observation().setEffective(new DateTimeType("2020-03"));

    assertThat(clinicalDateOf(observation)).contains(Period.parse("2020-03", "2020-03"));
  }

  @Test
  void observationEffectiveInstantIsAZeroLengthInterval() {
    var instant = "2020-03-01T10:00:00.000+01:00";
    var observation = new Observation().setEffective(new InstantType(instant));

    assertThat(clinicalDateOf(observation)).contains(Period.parse(instant, instant));
  }

  @Test
  void observationEffectivePeriodIsTheInterval() {
    var observation = new Observation();
    observation.getEffectivePeriod().setStartElement(new DateTimeType("2020-03-01"));
    observation.getEffectivePeriod().setEndElement(new DateTimeType("2020-03-05"));

    assertThat(clinicalDateOf(observation)).contains(Period.parse("2020-03-01", "2020-03-05"));
  }

  @Test
  void encounterPeriodWithoutEndIsOpenEnded() {
    var encounter = new Encounter();
    encounter.getPeriod().setStartElement(new DateTimeType("2020-03-01"));

    assertThat(clinicalDateOf(encounter)).contains(Period.parseOpenEnded("2020-03-01"));
  }

  @Test
  void periodWithoutStartHasNoInterval() {
    var encounter = new Encounter();
    encounter.getPeriod().setEndElement(new DateTimeType("2020-03-05"));

    assertThat(clinicalDateOf(encounter)).isEmpty();
  }

  @Test
  void conditionUsesRecordedDate() {
    var condition = new Condition().setRecordedDateElement(new DateTimeType(DATE_TIME));

    assertThat(clinicalDateOf(condition)).contains(Period.parse(DATE_TIME, DATE_TIME));
  }

  @Test
  void specimenUsesNestedCollectedDate() {
    var specimen = new Specimen();
    specimen.getCollection().setCollected(new DateTimeType(DATE_TIME));

    assertThat(clinicalDateOf(specimen)).contains(Period.parse(DATE_TIME, DATE_TIME));
  }

  @Test
  void unsupportedChoiceTypesHaveNoInterval() {
    assertThat(clinicalDateOf(new Observation().setEffective(new Timing()))).isEmpty();
    assertThat(clinicalDateOf(new Procedure().setPerformed(new StringType("yesterday")))).isEmpty();
    assertThat(clinicalDateOf(new Procedure().setPerformed(new Age()))).isEmpty();
  }

  @Test
  void missingDateHasNoInterval() {
    assertThat(clinicalDateOf(new Observation())).isEmpty();
    assertThat(clinicalDateOf(new Observation().setEffective(new DateTimeType()))).isEmpty();
    assertThat(clinicalDateOf(new Specimen())).isEmpty();
  }

  @Test
  void unreadableDateHasNoInterval() {
    var observation = new Observation().setEffective(new DateTimeType());
    observation.getEffectiveDateTimeType().setValueAsString("2020-03-01T10:00:00");

    assertThat(clinicalDateOf(observation)).isEmpty();
  }

  @Test
  void periodStartWithoutValueHasNoInterval() {
    var encounter = new Encounter();
    encounter.getPeriod().setStartElement(new DateTimeType()).setEndElement(new DateTimeType());

    assertThat(clinicalDateOf(encounter)).isEmpty();
  }

  @Test
  void periodStartWithOnlyAnExtensionHasNoInterval() {
    var encounter = new Encounter();
    encounter
        .getPeriod()
        .setStartElement(absentDate())
        .setEndElement(new DateTimeType("2020-03-05"));

    assertThat(clinicalDateOf(encounter)).isEmpty();
  }

  @Test
  void periodEndWithOnlyAnExtensionIsOpenEnded() {
    var encounter = new Encounter();
    encounter
        .getPeriod()
        .setStartElement(new DateTimeType("2020-03-01"))
        .setEndElement(absentDate());

    assertThat(clinicalDateOf(encounter)).contains(Period.parseOpenEnded("2020-03-01"));
  }

  private static DateTimeType absentDate() {
    var date = new DateTimeType();
    date.addExtension(
        "http://hl7.org/fhir/StructureDefinition/data-absent-reason", new CodeType("unknown"));
    return date;
  }

  @Test
  void periodEndingBeforeItStartsHasNoInterval() {
    var encounter = new Encounter();
    encounter.getPeriod().setStartElement(new DateTimeType("2020-06-01"));
    encounter.getPeriod().setEndElement(new DateTimeType("2019-01-01"));

    assertThat(clinicalDateOf(encounter)).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("allPaths")
  void everyEntryOfTheTableIsRead(String type, String path) {
    var resource = (Resource) resourceWithDate(path);

    assertThat(clinicalDateOf(resource))
        .hasValueSatisfying(interval ->
            assertThat(interval.start().toInstant())
                .isEqualTo(Period.parse(DATE_TIME, DATE_TIME).start().toInstant()));
  }

  @ParameterizedTest
  @MethodSource("clinicalDatePaths")
  void clinicalDatePathsAreThoseOfTheHapiSearchParameterDate(String type, String path) {
    var hapiPath =
        FhirContext.forR4Cached().getResourceDefinition(type).getSearchParam("date").getPath();

    assertThat(hapiPath.replaceAll("^\\((.*) as dateTime\\)$", "$1")).isEqualTo(path);
  }

  static Stream<Arguments> allPaths() {
    return ClinicalDates.PATHS.entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
  }

  static Stream<Arguments> clinicalDatePaths() {
    return ClinicalDates.CLINICAL_DATE_PATHS.entrySet().stream()
        .map(e -> Arguments.of(e.getKey(), e.getValue()));
  }

  private static Base resourceWithDate(String path) {
    var names = path.split("\\.");
    var resource = FhirContext.forR4Cached().getResourceDefinition(names[0]).newInstance();
    var parent = (Base) resource;
    for (var i = 1; i < names.length - 1; i++) {
      parent = parent.addChild(names[i]);
    }
    var last = names[names.length - 1];
    var period = new org.hl7.fhir.r4.model.Period();
    period.setStartElement(new DateTimeType(DATE_TIME));
    for (var candidate :
        List.<Map.Entry<String, Base>>of(
            Map.entry(last + "[x]", new DateTimeType(DATE_TIME)),
            Map.entry(last, new DateTimeType(DATE_TIME)),
            Map.entry(last, new InstantType(DATE_TIME)),
            Map.entry(last, period))) {
      try {
        parent.setProperty(candidate.getKey(), candidate.getValue());
        return (Base) resource;
      } catch (FHIRException e) {
        // try the next element type
      }
    }
    throw new AssertionError("Cannot set a date at " + path);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "QuestionnaireResponse",
        "MedicationDispense",
        "DocumentReference",
        "ResearchSubject",
        "AdverseEvent",
        "Communication",
        "CommunicationRequest",
        "DeviceRequest",
        "DeviceUseStatement",
        "NutritionOrder",
        "VisionPrescription",
        "DetectedIssue",
        "Media",
        "ImmunizationEvaluation",
        "ImmunizationRecommendation",
        "RequestGroup",
        "SupplyDelivery",
        "DocumentManifest",
        "MeasureReport",
        "Appointment"
      })
  void clinicalPatientDataBeyondClinicalDateHasAnEquivalentDate(String type) {
    assertThat(ClinicalDates.PATHS).containsKey(type);
  }

  @Test
  void typeWithoutEntryInTheTableHasNoInterval() {
    assertThat(clinicalDateOf(new Patient())).isEmpty();
    assertThat(clinicalDateOf(new Medication())).isEmpty();
  }
}
