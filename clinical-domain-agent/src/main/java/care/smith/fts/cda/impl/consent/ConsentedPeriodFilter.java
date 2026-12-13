package care.smith.fts.cda.impl.consent;

import static care.smith.fts.cda.impl.consent.ClinicalDates.clinicalDateOf;
import static care.smith.fts.cda.impl.consent.PatientCompartment.inPatientCompartment;
import static java.util.concurrent.ConcurrentHashMap.newKeySet;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import care.smith.fts.api.ConsentedPatient.ConsentedPolicies;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Bundle.BundleEntryComponent;
import org.hl7.fhir.r4.model.Resource;

/**
 * Drops the resources of a bundle that the consent of a patient does not cover. A resource is
 * checked by the interval of its clinical date, see {@link ClinicalDates}:
 *
 * <ul>
 *   <li>the Patient itself and types outside the {@link PatientCompartment} are kept,
 *   <li>types without an entry in the date table are kept, because their time cannot be checked,
 *   <li>resources of the other types are kept if {@link ConsentedPolicies#covers} their interval.
 * </ul>
 */
@Slf4j
public final class ConsentedPeriodFilter {

  /** Types with resources without readable date that were already reported, to warn only once. */
  private final Set<String> reportedNoDateTypes = newKeySet();

  /** Why an entry is kept or dropped. */
  private enum Verdict {
    KEPT,
    NOT_COVERED,
    NO_DATE,
    NO_RESOURCE
  }

  /**
   * @param bundle the bundle to filter, not modified
   * @param policies the consented policies of the patient the bundle is about
   * @return a bundle with the type and links of {@code bundle} and the entries consent covers
   */
  public Bundle keepConsented(Bundle bundle, ConsentedPolicies policies) {
    var byVerdict =
        bundle.getEntry().stream().collect(groupingBy(e -> verdict(e.getResource(), policies)));
    logDropped(byVerdict);

    var result = new Bundle();
    result.setIdElement(bundle.getIdElement());
    result.setMeta(bundle.getMeta());
    result.setType(bundle.getType());
    result.setLink(bundle.getLink());
    result.setEntry(byVerdict.getOrDefault(Verdict.KEPT, List.of()));
    return result;
  }

  /**
   * @param resource the resource of an entry, or {@code null}; not {@code hasResource()}, which
   *     treats a resource without content as absent
   */
  private static Verdict verdict(Resource resource, ConsentedPolicies policies) {
    if (resource == null) {
      return Verdict.NO_RESOURCE;
    }
    var type = resource.fhirType();
    if (type.equals("Patient")
        || !inPatientCompartment(type)
        || !ClinicalDates.PATHS.containsKey(type)) {
      return Verdict.KEPT;
    }
    return clinicalDateOf(resource)
        .map(date -> policies.covers(date) ? Verdict.KEPT : Verdict.NOT_COVERED)
        .orElse(Verdict.NO_DATE);
  }

  private void logDropped(Map<Verdict, List<BundleEntryComponent>> byVerdict) {
    var notCovered = byVerdict.getOrDefault(Verdict.NOT_COVERED, List.of());
    if (!notCovered.isEmpty()) {
      log.debug("Dropped resources not covered by consent, by type: {}", countByType(notCovered));
    }
    var noDate = byVerdict.getOrDefault(Verdict.NO_DATE, List.of());
    if (!noDate.isEmpty()) {
      logOncePerType(
          reportedNoDateTypes,
          "Dropped resources without a readable clinical date, by type: {}",
          countByType(noDate));
    }
    var noResource = byVerdict.getOrDefault(Verdict.NO_RESOURCE, List.of());
    if (!noResource.isEmpty()) {
      log.warn("Dropped {} bundle entries without resource", noResource.size());
    }
  }

  /** Warns if a type in {@code counts} is new to {@code reported}, else logs at debug level. */
  private static void logOncePerType(
      Set<String> reported, String message, Map<String, Long> counts) {
    var newTypes = counts.keySet().stream().filter(reported::add).count();
    if (newTypes > 0) {
      log.warn(message, counts);
    } else {
      log.debug(message, counts);
    }
  }

  private static Map<String, Long> countByType(List<BundleEntryComponent> entries) {
    return entries.stream()
        .map(entry -> entry.getResource().fhirType())
        .collect(groupingBy(type -> type, counting()));
  }
}
