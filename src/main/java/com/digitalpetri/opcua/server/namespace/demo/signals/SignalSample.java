package com.digitalpetri.opcua.server.namespace.demo.signals;

import java.time.Instant;
import java.util.Locale;
import java.util.Random;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;

/** A complete sample on the shared 100 ms timeline, reproducible without replaying prior ticks. */
final class SignalSample {

  static final int INTERVAL_MILLIS = 100;

  private static final int STEP_TICKS = 120;
  private static final int BATCH_TICKS = 2 * STEP_TICKS;

  // One cycle of bounded sensor noise. Sampling order and client count cannot affect it.
  private static final double[] NOISE = new Random(42).doubles(BATCH_TICKS, -1.5, 1.5).toArray();

  final long tick;
  private final DateTime time;

  final DataValue sine;
  final DataValue cosine;
  final DataValue triangle;
  final DataValue sawtooth;
  final DataValue square;
  final DataValue pulse;

  final DataValue setpoint;
  final DataValue temperature;
  final DataValue temperatureNoisy;
  final DataValue heaterOutput;
  final DataValue heaterEnabled;
  final DataValue batchId;

  final DataValue intermittent;
  final DataValue uncertain;
  final DataValue spikes;
  final DataValue counter;
  final DataValue slow;

  SignalSample(Instant start, long tick) {
    this.tick = tick;
    time = new DateTime(start.plusMillis(tick * INTERVAL_MILLIS));

    int phase = (int) (tick % 200);
    double angle = Math.TAU * phase / 200;
    sine = good(100 * Math.sin(angle));
    cosine = good(100 * Math.cos(angle));
    triangle = good(100.0 - 2 * Math.abs((phase + 50) % 200 - 100));
    sawtooth = good(-100.0 + 200.0 * phase / 199);
    square = good(phase < 100 ? 100.0 : -100.0);
    pulse = good(tick % 100 < 20);

    // Alternate heating and cooling steps every 12 s. Taper the damped response to zero
    // residual error at the next step so the measured temperature stays continuous.
    int cycle = (int) (tick % BATCH_TICKS);
    boolean heating = cycle < STEP_TICKS;
    double target = heating ? 75 : 45;
    double progress = (cycle % STEP_TICKS) / (double) STEP_TICKS;
    double seconds = (cycle % STEP_TICKS) * INTERVAL_MILLIS / 1000.0;
    double omega = Math.PI / 5;
    double residual =
        Math.exp(-0.36 * seconds)
            * (1 - progress * progress)
            * (Math.cos(omega * seconds) + 0.36 / omega * Math.sin(omega * seconds));
    double measured = target + (heating ? -30 : 30) * residual;

    // Bias for heat loss at the target, plus proportional correction of the tracking error.
    double output = Math.clamp((heating ? 52 : 12) + 4 * (target - measured), 0.0, 100.0);
    setpoint = good(target);
    temperature = good(measured);
    temperatureNoisy = good(measured + NOISE[cycle]);
    heaterOutput = good(output);
    heaterEnabled = good(output > 0);
    batchId = good(String.format(Locale.ROOT, "B-%03d", tick / BATCH_TICKS + 1));

    // Stagger the two quality windows so one trace is always a good reference for the other.
    int qualityPhase = (int) (tick % 120);
    intermittent =
        qualityPhase >= 90
            ? new DataValue(
                Variant.NULL_VALUE, new StatusCode(StatusCodes.Bad_NoCommunication), time)
            : sine;
    uncertain =
        qualityPhase >= 30 && qualityPhase < 60
            ? cosine.withStatus(new StatusCode(StatusCodes.Uncertain_SensorNotAccurate))
            : cosine;

    // Drift relative to a 1 s publish cycle, alternating a visible peak with an easy-to-miss one.
    int peak = (int) (tick % 106);
    if (peak < 15) {
      spikes = good(80.0);
    } else if (peak >= 53 && peak < 55) {
      spikes = good(100.0);
    } else {
      spikes = good(10 + 4 * Math.sin(angle));
    }

    counter = good(10_000_000_000L + tick);
    slow = good(20.0 + 15 * ((tick / 100) % 5));
  }

  private DataValue good(Object value) {
    return new DataValue(Variant.of(value), StatusCode.GOOD, time);
  }
}
