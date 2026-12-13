package care.smith.fts.cda.impl.consent;

import static ca.uhn.fhir.context.FhirContext.forR4Cached;
import static java.util.stream.Collectors.toUnmodifiableSet;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.context.RuntimeSearchParam;
import java.util.Set;

/** The FHIR R4 Patient compartment: the resource types that hold data about a patient. */
public interface PatientCompartment {

  Set<String> RESOURCE_TYPES = resourceTypes(forR4Cached());

  /**
   * @param resourceType the FHIR resource type name
   * @return {@code true} if resources of the type can belong to a patient's compartment
   */
  static boolean inPatientCompartment(String resourceType) {
    return RESOURCE_TYPES.contains(resourceType);
  }

  private static Set<String> resourceTypes(FhirContext context) {
    return context.getResourceTypes().stream()
        .filter(type -> providesMembership(context, type))
        .collect(toUnmodifiableSet());
  }

  private static boolean providesMembership(FhirContext context, String type) {
    return context.getResourceDefinition(type).getSearchParams().stream()
        .map(RuntimeSearchParam::getProvidesMembershipInCompartments)
        .anyMatch(compartments -> compartments != null && compartments.contains("Patient"));
  }
}
