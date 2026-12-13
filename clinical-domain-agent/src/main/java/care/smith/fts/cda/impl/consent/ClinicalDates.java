package care.smith.fts.cda.impl.consent;

import static care.smith.fts.api.Period.tryParse;
import static care.smith.fts.api.Period.tryParseOpenEnded;
import static java.util.Arrays.stream;
import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;
import static java.util.stream.Collectors.toUnmodifiableMap;
import static java.util.stream.Stream.concat;

import care.smith.fts.api.Period;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.BaseDateTimeType;
import org.hl7.fhir.r4.model.Resource;

/**
 * The interval of a resource's clinical date, i.e. the time the resource's content is about. Which
 * element counts is fixed per resource type in {@link #PATHS}.
 *
 * <p>A date is read as the interval it stands for: a date-time is a zero-length interval, widened
 * to its precision (a month stands for the whole month); a period without end is open-ended.
 */
public interface ClinicalDates {

  /**
   * The elements of the FHIR search parameter {@code clinical-date}, per resource type. A trailing
   * choice type is written without {@code [x]}.
   */
  Map<String, String> CLINICAL_DATE_PATHS =
      pathsOf(
          "AllergyIntolerance.recordedDate",
          "CarePlan.period",
          "CareTeam.period",
          "ClinicalImpression.date",
          "Composition.date",
          "Consent.dateTime",
          "DiagnosticReport.effective",
          "Encounter.period",
          "EpisodeOfCare.period",
          "FamilyMemberHistory.date",
          "Flag.period",
          "Immunization.occurrence",
          "List.date",
          "Observation.effective",
          "Procedure.performed",
          "RiskAssessment.occurrence",
          "SupplyRequest.authoredOn");

  /** The elements that play the role of a clinical date for types outside {@code clinical-date}. */
  Map<String, String> EQUIVALENT_PATHS =
      pathsOf(
          "Condition.recordedDate",
          "MedicationAdministration.effective",
          "MedicationStatement.effective",
          "MedicationRequest.authoredOn",
          "ServiceRequest.authoredOn",
          "Specimen.collection.collected",
          "ImagingStudy.started",
          "QuestionnaireResponse.authored",
          "MedicationDispense.whenHandedOver",
          "DocumentReference.date",
          "ResearchSubject.period",
          "AdverseEvent.date",
          "Communication.sent",
          "CommunicationRequest.authoredOn",
          "DeviceRequest.authoredOn",
          "DeviceUseStatement.timing",
          "NutritionOrder.dateTime",
          "VisionPrescription.dateWritten",
          "DetectedIssue.identified",
          "Media.created",
          "ImmunizationEvaluation.date",
          "ImmunizationRecommendation.date",
          "RequestGroup.authoredOn",
          "SupplyDelivery.occurrence",
          "DocumentManifest.created",
          "MeasureReport.date",
          "Appointment.start");

  Map<String, String> PATHS =
      concat(CLINICAL_DATE_PATHS.entrySet().stream(), EQUIVALENT_PATHS.entrySet().stream())
          .collect(toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));

  /**
   * @param resource the resource to read the date of
   * @return the interval of the clinical date, or empty if the resource type has no clinical date
   *     in {@link #PATHS} or the date is missing, unreadable or of an unsupported type
   */
  static Optional<Period> clinicalDateOf(Resource resource) {
    return ofNullable(PATHS.get(resource.fhirType())).flatMap(path -> dateAt(resource, path));
  }

  private static Map<String, String> pathsOf(String... paths) {
    return stream(paths)
        .collect(toUnmodifiableMap(path -> path.substring(0, path.indexOf('.')), path -> path));
  }

  private static Optional<Period> dateAt(Resource resource, String path) {
    var names = path.substring(path.indexOf('.') + 1).split("\\.");
    var values = List.<Base>of(resource);
    for (var name : names) {
      values = values.stream().flatMap(v -> v.listChildrenByName(name).stream()).toList();
    }
    return values.stream().findFirst().flatMap(ClinicalDates::toInterval);
  }

  private static Optional<Period> toInterval(Base value) {
    if (value instanceof BaseDateTimeType date && date.hasValue()) {
      var v = date.getValueAsString();
      return tryParse(v, v);
    }
    if (value instanceof org.hl7.fhir.r4.model.Period period) {
      return fromFhirPeriod(period);
    }
    return empty();
  }

  /** A period without start has no interval; one with end before start is unreadable. */
  private static Optional<Period> fromFhirPeriod(org.hl7.fhir.r4.model.Period period) {
    if (!(period.hasStartElement() && period.getStartElement().hasValue())) {
      return empty();
    }
    var start = period.getStartElement().getValueAsString();
    var interval =
        period.hasEndElement() && period.getEndElement().hasValue()
            ? tryParse(start, period.getEndElement().getValueAsString())
            : tryParseOpenEnded(start);
    return interval.filter(p -> p.end().map(end -> !end.isBefore(p.start())).orElse(true));
  }
}
