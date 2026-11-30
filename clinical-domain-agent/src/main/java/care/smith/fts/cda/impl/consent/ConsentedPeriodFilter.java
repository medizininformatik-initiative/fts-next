package care.smith.fts.cda.impl.consent;

import static care.smith.fts.cda.impl.consent.ClinicalDates.clinicalDateOf;
import static care.smith.fts.cda.impl.consent.PatientCompartment.inPatientCompartment;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import care.smith.fts.api.ConsentedPatient.ConsentedPolicies;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
 *   <li>other types need an entry in the date table, else they are dropped,
 *   <li>dated resources are kept if {@link ConsentedPolicies#covers} their interval.
 * </ul>
 */
@Slf4j
public final class ConsentedPeriodFilter {

  /** Types without a clinical date that were already reported, so each one warns only once. */
  private final Set<String> reportedUndatedTypes = ConcurrentHashMap.newKeySet();

  /** Why an entry is kept or dropped. */
  private enum Verdict {
    KEPT,
    NOT_COVERED,
    UNDATED,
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
    if (type.equals("Patient") || !inPatientCompartment(type)) {
      return Verdict.KEPT;
    }
    if (!ClinicalDates.PATHS.containsKey(type)) {
      return Verdict.UNDATED;
    }
    return clinicalDateOf(resource).map(policies::covers).orElse(false)
        ? Verdict.KEPT
        : Verdict.NOT_COVERED;
  }

  private void logDropped(Map<Verdict, List<BundleEntryComponent>> byVerdict) {
    var notCovered = byVerdict.getOrDefault(Verdict.NOT_COVERED, List.of());
    if (!notCovered.isEmpty()) {
      log.debug("Dropped resources not covered by consent, by type: {}", countByType(notCovered));
    }
    var undated = byVerdict.getOrDefault(Verdict.UNDATED, List.of());
    if (!undated.isEmpty()) {
      var counts = countByType(undated);
      var message = "Dropped patient data of types without a clinical date, by type: {}";
      if (counts.keySet().stream().anyMatch(reportedUndatedTypes::add)) {
        log.warn(message, counts);
      } else {
        log.debug(message, counts);
      }
    }
    var noResource = byVerdict.getOrDefault(Verdict.NO_RESOURCE, List.of());
    if (!noResource.isEmpty()) {
      log.warn("Dropped {} bundle entries without resource", noResource.size());
    }
  }

  private static Map<String, Long> countByType(List<BundleEntryComponent> entries) {
    return entries.stream()
        .map(entry -> entry.getResource().fhirType())
        .collect(groupingBy(type -> type, counting()));
  }
}
