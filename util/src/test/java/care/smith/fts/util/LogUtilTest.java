package care.smith.fts.util;

import static care.smith.fts.util.LogUtil.errorMessages;
import static care.smith.fts.util.LogUtil.errorType;
import static care.smith.fts.util.LogUtil.stackTraceWithoutMessages;
import static care.smith.fts.util.LogUtil.traceException;
import static care.smith.fts.util.LogUtil.warnWithDebugException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;

@ExtendWith(MockitoExtension.class)
class LogUtilTest {

  @Mock Logger log;

  @Test
  void debugHasException() {
    var msg = "message-115091";
    var e = new Exception("message-115012");
    given(log.isDebugEnabled()).willReturn(true);

    warnWithDebugException(log, msg, e);

    verify(log).warn(msg, e);
  }

  @Test
  void errorTypeIsSimpleClassNameWithoutMessage() {
    var e = new IllegalStateException("patient-114562");

    assertThat(errorType(e)).isEqualTo("IllegalStateException");
  }

  @Test
  void errorTypeNamesCauseChainWithoutMessages() {
    var root = new IllegalArgumentException("patient-114562");
    var cause = new IllegalStateException("patient-114563", root);
    var e = new RuntimeException("patient-114564", cause);

    assertThat(errorType(e))
        .isEqualTo("RuntimeException(IllegalStateException(IllegalArgumentException))");
  }

  @Test
  void errorTypeStopsAtCyclicCause() {
    var e = new RuntimeException();
    var cause = new IllegalStateException(e);
    e.initCause(cause);

    assertThat(errorType(e)).isEqualTo("RuntimeException(IllegalStateException)");
  }

  @Test
  void errorMessagesJoinsMessagesOfCauseChain() {
    var root = new IllegalArgumentException("Connection refused: hds/10.0.0.12:8080");
    var e = new IllegalStateException("Retries exhausted: 3/3", root);

    assertThat(errorMessages(e))
        .isEqualTo("Retries exhausted: 3/3; caused by: Connection refused: hds/10.0.0.12:8080");
  }

  @Test
  void errorMessagesSkipsMessagesAlreadyGiven() {
    var root = new IllegalArgumentException("Connection refused");
    var cause = new IllegalStateException("Connection refused: hds/10.0.0.12:8080", root);
    var e = new RuntimeException(cause);

    assertThat(errorMessages(e))
        .isEqualTo("java.lang.IllegalStateException: Connection refused: hds/10.0.0.12:8080");
  }

  @Test
  void errorMessagesKeepsShortCauseMessageWithinEarlierMessage() {
    var cause = new IllegalArgumentException("Bad Request");
    var e = new IllegalStateException("400 Bad Request from POST /api/v2/rd", cause);

    assertThat(errorMessages(e))
        .isEqualTo("400 Bad Request from POST /api/v2/rd; caused by: Bad Request");
  }

  @Test
  void errorTypeNamesAnonymousClassByName() {
    var e = new RuntimeException() {};

    assertThat(errorType(e)).isEqualTo(e.getClass().getName()).isNotBlank();
    assertThat(errorMessages(e)).isEqualTo(e.getClass().getName());
  }

  @Test
  void errorMessagesNamesTypeOfErrorWithoutMessage() {
    var e = new IllegalStateException(null, new IllegalArgumentException("boom"));

    assertThat(errorMessages(e)).isEqualTo("IllegalStateException; caused by: boom");
  }

  @Test
  void errorMessagesStopsAtCyclicCause() {
    var e = new RuntimeException("outer");
    e.initCause(new IllegalStateException("inner", e));

    assertThat(errorMessages(e)).isEqualTo("outer; caused by: inner");
  }

  @Test
  void stackTraceWithoutMessagesFoldsFramesLikeJava() {
    var e = new IllegalStateException(new IllegalArgumentException());
    var printed = new StringWriter();
    e.printStackTrace(new PrintWriter(printed));

    var expected =
        printed
            .toString()
            .replaceFirst(
                "java.lang.IllegalStateException: java.lang.IllegalArgumentException",
                "java.lang.IllegalStateException");
    assertThat(stackTraceWithoutMessages(e) + System.lineSeparator())
        .contains("\t... ")
        .isEqualTo(expected);
  }

  @Test
  void stackTraceWithoutMessagesHasTypesAndFramesOfCauseChain() {
    var cause = new IllegalArgumentException("patient-114562");
    var e = new IllegalStateException("patient-114563", cause);

    var stackTrace = stackTraceWithoutMessages(e);

    assertThat(stackTrace)
        .startsWith("java.lang.IllegalStateException\n\tat " + e.getStackTrace()[0])
        .contains(
            "\nCaused by: java.lang.IllegalArgumentException\n\tat " + cause.getStackTrace()[0])
        .doesNotContain("patient-");
  }

  @Test
  void traceExceptionLogsStackTraceAtTrace() {
    var e = new Exception("message-114562");
    given(log.isTraceEnabled()).willReturn(true);

    traceException(log, e);

    verify(log).trace("Stack trace", e);
  }

  @Test
  void traceExceptionLogsNothingBelowTrace() {
    var e = new Exception("message-114562");
    given(log.isTraceEnabled()).willReturn(false);

    traceException(log, e);

    verify(log).isTraceEnabled();
    verifyNoMoreInteractions(log);
  }

  @Test
  void noDebugHasNoException() {
    var msg = "message-114539";
    var e = new Exception("message-114562");
    given(log.isDebugEnabled()).willReturn(false);

    warnWithDebugException(log, msg, e);

    verify(log).warn(msg);
  }
}
