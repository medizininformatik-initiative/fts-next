# Data Selector <Badge type="tip" text="Clinical Domain Agent" /> <Badge type="warning" text="Since 5.0" />

This document describes the configuration options available for managing data selection in the
`dataSelector` section of the project configuration file. The `dataSelector` section defines
parameters for fetching and resolving patient records from a FHIR server.

## Configuration Example

The `dataSelector` section allows different implementations to be used for selecting transfer data,
at the moment there is only one implementation available out-of-the-box: `everything`

```yaml
dataSelector:
  ignoreConsent: false
  everything:
    fhirServer:
      baseUrl: http://cd-hds:8080/fhir
      auth: [ ... ]
      ssl: [ ... ]
    pageSize: 500
```

## Fields

### `ignoreConsent` <Badge type="tip" text="Optional" /> <Badge type="warning" text="Since 5.3" />

* **Description**: If true this tells the implementation to ignore consent.
  The details are specific to the implementation.
* **Type**: Boolean
* **Default**: false
* **Example**:
  ```yaml
    ignoreConsent: true
  ```

### `everything` <Badge type="warning" text="Since 5.0" />

The "everything" data selector uses the FHIR servers `patient/$everything` operation to fetch data.

If ignoreConsent=false, only data within the consented period is requested from the health data
server and patient resources without a valid consented period are skipped entirely.

#### Consent Check

The consented period in the request runs from the latest start to the earliest end of the
policies, using per policy the earliest start and the latest end of its periods. It can therefore
contain gaps between the periods of one policy. The server may also return resources it did not
narrow. Therefore, if ignoreConsent=false, the agent checks every returned resource against the
consented periods of the patient and drops what consent does not cover. With ignoreConsent=true
nothing is dropped.

* **Patient** resources are kept.
* Resource types outside the
  [FHIR Patient compartment](https://hl7.org/fhir/R4/compartmentdefinition-patient.html), e.g.
  `Medication`, `Organization`, `Practitioner` or `Location`, are kept, because they carry no
  patient data.
* Types in the Patient compartment that are not in the date table below, e.g. `RelatedPerson` or
  `Coverage`, are kept without a check, since their time cannot be checked. If such a type must
  not be transferred, remove it in the deidentifier profile.
* Resources of the types in the date table are kept if the interval of their clinical date lies
  completely within one consented period of **every** required policy. Bounds are inclusive and
  adjacent periods are not merged. A resource whose date is missing, unreadable or of an
  unsupported type (`Timing`, `string`, `Age`, `Range`) is dropped. The agent logs a warning
  with the number of these resources per type, once per type; later drops of the same type are
  logged at debug level.
* A date-time is a zero-length interval. A partial date is widened to the whole year, month or day,
  using the time zone of the agent, as for consent dates. A `Period` without start is dropped, a
  `Period` without end is open-ended and passes only an open-ended consent.
* A page of which no resource is kept is not passed on.
* Dropped resources are not removed from references of other resources, so these references may
  dangle. The logs only contain the number of dropped resources per type, never their ids or
  values.

| Resource type              | Clinical date             |
|----------------------------|---------------------------|
| AdverseEvent               | `date`                    |
| AllergyIntolerance         | `recordedDate`            |
| Appointment                | `start`                   |
| CarePlan                   | `period`                  |
| CareTeam                   | `period`                  |
| ClinicalImpression         | `date`                    |
| Communication              | `sent`                    |
| CommunicationRequest       | `authoredOn`              |
| Composition                | `date`                    |
| Condition                  | `recordedDate`            |
| Consent                    | `dateTime`                |
| DetectedIssue              | `identified[x]`           |
| DeviceRequest              | `authoredOn`              |
| DeviceUseStatement         | `timing[x]`               |
| DiagnosticReport           | `effective[x]`            |
| DocumentManifest           | `created`                 |
| DocumentReference          | `date`                    |
| Encounter                  | `period`                  |
| EpisodeOfCare              | `period`                  |
| FamilyMemberHistory        | `date`                    |
| Flag                       | `period`                  |
| ImagingStudy               | `started`                 |
| Immunization               | `occurrence[x]`           |
| ImmunizationEvaluation     | `date`                    |
| ImmunizationRecommendation | `date`                    |
| List                       | `date`                    |
| MeasureReport              | `date`                    |
| Media                      | `created[x]`              |
| MedicationAdministration   | `effective[x]`            |
| MedicationDispense         | `whenHandedOver`          |
| MedicationRequest          | `authoredOn`              |
| MedicationStatement        | `effective[x]`            |
| NutritionOrder             | `dateTime`                |
| Observation                | `effective[x]`            |
| Procedure                  | `performed[x]`            |
| QuestionnaireResponse      | `authored`                |
| RequestGroup               | `authoredOn`              |
| ResearchSubject            | `period`                  |
| RiskAssessment             | `occurrence[x]`           |
| ServiceRequest             | `authoredOn`              |
| Specimen                   | `collection.collected[x]` |
| SupplyDelivery             | `occurrence[x]`           |
| SupplyRequest              | `authoredOn`              |
| VisionPrescription         | `dateWritten`             |

The table follows the FHIR search parameter `clinical-date`. For the other types in the table,
an equivalent element is used instead, e.g. `Condition.recordedDate` or
`Specimen.collection.collected`. The table is fixed and not configurable.

#### `fhirServer` <Badge type="warning" text="Since 5.0" />

* **Description**: Specifies connection settings of the FHIR server endpoint used for fetching
  patient resources.
* **Type**: [`HttpClientConfig`](../types/HttpClientConfig)
* **Example**:
  ```yaml
    fhirServer:
      baseUrl: http://my-fhir-server:8080/fhir
      auth: [ ... ]
      ssl: [ ... ]
  ```

#### `pageSize` <Badge type="tip" text="Optional" /> <Badge type="warning" text="Since 5.1" />

* **Description**: Specifies the maximum number of FHIR resources to be included in a single bundle
  when requesting data from the clinical domain health data storage (cd-hds).
  This parameter helps control memory usage and network load by limiting the size of data transfers.
* **Type**: Integer
* **Default**: 500
* **Example**:
  ```yaml
    pageSize: 1000

## Notes

* Ensure the FHIR server endpoint is accessible and configured correctly for data retrieval.
* Patient identifiers are resolved using the `patientIdentifierSystem` configured in the
  [CohortSelector](./cohort-selector.md).

## References

* [Operation $everything on Patient](https://www.hl7.org/fhir/R4/patient-operation-everything.html)
* [Blaze Documentation](https://samply.github.io/blaze/api/operation-patient-everything)
