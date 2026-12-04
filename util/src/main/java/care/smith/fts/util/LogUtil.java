package care.smith.fts.util;

import static java.lang.Math.min;
import static java.util.Arrays.stream;
import static java.util.Collections.newSetFromMap;
import static java.util.Objects.requireNonNullElseGet;
import static java.util.stream.Collectors.joining;
import static java.util.stream.IntStream.range;
import static java.util.stream.Stream.iterate;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;

public interface LogUtil {
  static void warnWithDebugException(Logger log, String msg, Throwable e) {
    if (log.isDebugEnabled()) {
      log.warn(msg, e);
    } else {
      log.warn(msg);
    }
  }

  /**
   * The types of an error and its causes, e.g. {@code
   * RetryExhaustedException(WebClientRequestException)}, for logs that must not contain patient
   * data. Error messages may contain patient data, e.g. a request URL with a patient's id.
   */
  static String errorType(Throwable e) {
    var types = causeChain(e).stream().map(LogUtil::typeName).toList();
    return String.join("(", types) + ")".repeat(types.size() - 1);
  }

  /**
   * The messages of an error and its causes, e.g. {@code Retries exhausted: 3/3; caused by:
   * Connection refused: hds/10.0.0.12:8080}. A cause's message that its error's message starts or
   * ends with is left out. The messages may contain patient data, so they belong in places that may
   * hold it, never in logs.
   */
  static String errorMessages(Throwable e) {
    var messages = causeChain(e).stream().map(LogUtil::messageOrType).toList();
    return range(0, messages.size())
        .filter(i -> i == 0 || !repeats(messages.get(i - 1), messages.get(i)))
        .mapToObj(messages::get)
        .collect(joining("; caused by: "));
  }

  /**
   * The stack trace of an error and its causes like {@link Throwable#printStackTrace()}, but with
   * types and frames only, for logs that must not contain patient data, which the messages may
   * contain.
   */
  static String stackTraceWithoutMessages(Throwable e) {
    var chain = causeChain(e);
    return range(0, chain.size())
        .mapToObj(i -> typeAndFrames(chain.get(i), i == 0 ? null : chain.get(i - 1)))
        .collect(joining("\nCaused by: "));
  }

  /** Logs the stack trace of an error at trace level only, as its messages may name patients. */
  static void traceException(Logger log, Throwable e) {
    if (log.isTraceEnabled()) {
      log.trace("Stack trace", e);
    }
  }

  private static List<Throwable> causeChain(Throwable e) {
    var seen = newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
    return iterate(e, Objects::nonNull, Throwable::getCause).takeWhile(seen::add).toList();
  }

  /** The simple name, or the full name of an anonymous class, whose simple name is empty. */
  private static String typeName(Throwable e) {
    var simpleName = e.getClass().getSimpleName();
    return simpleName.isEmpty() ? e.getClass().getName() : simpleName;
  }

  private static String messageOrType(Throwable e) {
    return requireNonNullElseGet(e.getMessage(), () -> typeName(e));
  }

  private static boolean repeats(String message, String causeMessage) {
    return message.startsWith(causeMessage) || message.endsWith(causeMessage);
  }

  /** Folds the frames in common with the enclosing error, as {@link Throwable} does. */
  private static String typeAndFrames(Throwable e, Throwable enclosing) {
    var frames = e.getStackTrace();
    var inCommon = enclosing == null ? 0 : framesInCommon(frames, enclosing.getStackTrace());
    var own = stream(frames, 0, frames.length - inCommon).map(frame -> "\n\tat " + frame);
    var folded = inCommon == 0 ? "" : "\n\t... %d more".formatted(inCommon);
    return e.getClass().getName() + own.collect(joining()) + folded;
  }

  private static int framesInCommon(StackTraceElement[] frames, StackTraceElement[] enclosing) {
    return (int)
        range(0, min(frames.length, enclosing.length))
            .takeWhile(
                i -> frames[frames.length - 1 - i].equals(enclosing[enclosing.length - 1 - i]))
            .count();
  }
}
