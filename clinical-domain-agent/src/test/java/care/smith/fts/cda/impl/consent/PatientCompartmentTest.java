package care.smith.fts.cda.impl.consent;

import static care.smith.fts.cda.impl.consent.PatientCompartment.inPatientCompartment;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PatientCompartmentTest {

  /** The resource types of the FHIR R4 CompartmentDefinition "patient". */
  private static final String[] R4_PATIENT_COMPARTMENT = {
    "Account",
    "AdverseEvent",
    "AllergyIntolerance",
    "Appointment",
    "AppointmentResponse",
    "AuditEvent",
    "Basic",
    "BodyStructure",
    "CarePlan",
    "CareTeam",
    "ChargeItem",
    "Claim",
    "ClaimResponse",
    "ClinicalImpression",
    "Communication",
    "CommunicationRequest",
    "Composition",
    "Condition",
    "Consent",
    "Coverage",
    "CoverageEligibilityRequest",
    "CoverageEligibilityResponse",
    "DetectedIssue",
    "DeviceRequest",
    "DeviceUseStatement",
    "DiagnosticReport",
    "DocumentManifest",
    "DocumentReference",
    "Encounter",
    "EnrollmentRequest",
    "EpisodeOfCare",
    "ExplanationOfBenefit",
    "FamilyMemberHistory",
    "Flag",
    "Goal",
    "Group",
    "ImagingStudy",
    "Immunization",
    "ImmunizationEvaluation",
    "ImmunizationRecommendation",
    "Invoice",
    "List",
    "MeasureReport",
    "Media",
    "MedicationAdministration",
    "MedicationDispense",
    "MedicationRequest",
    "MedicationStatement",
    "MolecularSequence",
    "NutritionOrder",
    "Observation",
    "Person",
    "Procedure",
    "Provenance",
    "QuestionnaireResponse",
    "RelatedPerson",
    "RequestGroup",
    "ResearchSubject",
    "RiskAssessment",
    "Schedule",
    "ServiceRequest",
    "Specimen",
    "SupplyDelivery",
    "SupplyRequest",
    "VisionPrescription"
  };

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Observation",
        "Condition",
        "Encounter",
        "Procedure",
        "MedicationAdministration",
        "MedicationStatement",
        "Specimen",
        "DiagnosticReport"
      })
  void clinicalTypesAreInThePatientCompartment(String type) {
    assertThat(inPatientCompartment(type)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"Medication", "Organization", "Practitioner", "Location"})
  void typesWithoutPatientDataAreNotInThePatientCompartment(String type) {
    assertThat(inPatientCompartment(type)).isFalse();
  }

  @Test
  void containsEveryTypeOfTheR4PatientCompartment() {
    assertThat(PatientCompartment.RESOURCE_TYPES).contains(R4_PATIENT_COMPARTMENT);
  }

  @Test
  void containsEveryTypeOfTheDateTable() {
    assertThat(ClinicalDates.PATHS.keySet()).allMatch(PatientCompartment::inPatientCompartment);
  }
}
