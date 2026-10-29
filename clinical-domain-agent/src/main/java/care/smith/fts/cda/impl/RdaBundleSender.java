package care.smith.fts.cda.impl;

import static care.smith.fts.util.LogUtil.errorType;
import static care.smith.fts.util.LogUtil.traceException;
import static care.smith.fts.util.fhir.FhirUtils.resourceStream;
import static care.smith.fts.util.fhir.FhirUtils.toBundle;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Stream.concat;
import static java.util.stream.Stream.of;
import static org.springframework.http.HttpHeaders.CONTENT_LOCATION;
import static org.springframework.http.HttpHeaders.RETRY_AFTER;
import static org.springframework.http.HttpStatus.ACCEPTED;
import static org.springframework.http.HttpStatus.OK;

import care.smith.fts.api.TransportBundle;
import care.smith.fts.api.cda.BundleSender;
import care.smith.fts.util.MediaTypes;
import care.smith.fts.util.RetryStrategy;
import care.smith.fts.util.error.TransferProcessException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Parameters;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Slf4j
final class RdaBundleSender implements BundleSender {
  private final RdaBundleSenderConfig config;
  private final WebClient rdaClient;
  private final RetryStrategy retryStrategy;

  public RdaBundleSender(
      RdaBundleSenderConfig config, WebClient rdaClient, RetryStrategy retryStrategy) {
    this.config = config;
    this.rdaClient = rdaClient;
    this.retryStrategy = retryStrategy;
  }

  @Override
  public Mono<Result> send(TransportBundle bundle) {
    log.trace("send bundle with transferId {}", bundle.transferId());
    return sendBundle(toPlainBundle(requireNonNull(bundle))).map(v -> new Result());
  }

  private static Bundle toPlainBundle(TransportBundle transportBundle) {
    var resourceCount = transportBundle.bundle().getEntry().size();
    log.trace(
        "toPlainBundle: transferId {}, {} resources", transportBundle.transferId(), resourceCount);
    Parameters transportIdMap = new Parameters();
    transportIdMap.setId("transfer-id");
    transportIdMap.addParameter("id", transportBundle.transferId());
    var bundle = transportBundle.bundle();
    return concat(of(transportIdMap), resourceStream(bundle)).collect(toBundle(bundle.getType()));
  }

  private Mono<ResponseEntity<Void>> sendBundle(Bundle bundle) {
    log.trace("sendBundle to project {}", config.project());
    return rdaClient
        .post()
        .uri("/api/v2/process/{project}/patient", Map.of("project", config.project()))
        .headers(h -> h.setContentType(MediaTypes.APPLICATION_FHIR_JSON))
        .bodyValue(requireNonNull(bundle))
        .retrieve()
        .toBodilessEntity()
        .flatMap(this::processOrWaitForRDACompleted)
        .retryWhen(retryStrategy.forRequest("sendBundleToRda"))
        .doOnError(e -> {
          log.error("Unable to send Bundle to RDA: {}", errorType(e));
          traceException(log, e);
        });
  }

  private Mono<ResponseEntity<Void>> processOrWaitForRDACompleted(ResponseEntity<Void> response) {
    if (response.getStatusCode() == OK) {
      log.trace("RDA responded with OK, sync path");
      return Mono.just(response);
    } else {
      log.trace("RDA responded with {}, async polling path", response.getStatusCode());
      return waitForRDACompleted(response);
    }
  }

  private static final int MAX_STATUS_POLLS = 10;

  private Mono<ResponseEntity<Void>> waitForRDACompleted(ResponseEntity<Void> response) {
    return Mono.just(response)
        .flatMap(this::extractStatusUri)
        .doOnNext(uri -> log.trace("Status Uri: {}", uri))
        .flatMap(uri ->
            fetchStatus(uri)
                .expand(r -> fetchStatus(uri).delayElement(Duration.ofSeconds(getRetryAfter(r))))
                .takeUntil(r -> r.getStatusCode() != ACCEPTED)
                .take(MAX_STATUS_POLLS)
                .last())
        .flatMap(r -> {
          var status = r.getStatusCode();
          if (status == OK) {
            return Mono.just(r);
          } else if (status == ACCEPTED) {
            var msg = "RDA polling budget exhausted after {} attempts, status still ACCEPTED";
            log.error(msg, MAX_STATUS_POLLS);
            return Mono.error(new TransferProcessException("RDA polling budget exhausted"));
          } else {
            log.error("Unexpected RDA status: {}", status);
            return Mono.error(new TransferProcessException("Unexpected RDA status: " + status));
          }
        });
  }

  private Mono<ResponseEntity<Void>> fetchStatus(URI uri) {
    log.trace("fetchStatus from {}", uri);
    return rdaClient
        .get()
        .uri(uri.toString())
        .retrieve()
        .toBodilessEntity()
        .doOnSuccess(r -> log.trace("fetchStatus response: {}", r.getStatusCode()));
  }

  private Mono<URI> extractStatusUri(ResponseEntity<Void> response) {
    HttpStatusCode statusCode = response.getStatusCode();
    if (!statusCode.equals(ACCEPTED)) {
      return Mono.error(new TransferProcessException("Require ACCEPTED status"));
    }

    var uri = response.getHeaders().get(CONTENT_LOCATION);
    log.trace("uri {}", uri);
    if (uri == null || uri.isEmpty() || uri.getFirst().isBlank()) {
      return Mono.error(new TransferProcessException("Missing Content-Location"));
    }

    return Mono.just(URI.create(uri.getFirst()));
  }

  private static final long DEFAULT_RETRY_AFTER_SECONDS = 1L;

  /**
   * @return the duration in seconds after which a retry may be performed. An absent, unparsable or
   *     negative header falls back to {@value #DEFAULT_RETRY_AFTER_SECONDS} second, so that a
   *     malformed hint can never poll the RDA harder than the default.
   */
  private static Long getRetryAfter(ResponseEntity<Void> response) {
    var retryAfter =
        Optional.ofNullable(response.getHeaders().get(RETRY_AFTER))
            .flatMap(values -> values.stream().findFirst())
            .flatMap(RdaBundleSender::parseRetryAfter)
            .filter(seconds -> seconds >= 0)
            .orElse(DEFAULT_RETRY_AFTER_SECONDS);
    log.trace("Retry-After: {}s", retryAfter);
    return retryAfter;
  }

  private static Optional<Long> parseRetryAfter(String s) {
    try {
      return Optional.of(Long.parseLong(s));
    } catch (NumberFormatException e) {
      log.warn("Failed to parse Retry-After header: {}", s);
      return Optional.empty();
    }
  }
}
