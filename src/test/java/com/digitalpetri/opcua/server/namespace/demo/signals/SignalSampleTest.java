package com.digitalpetri.opcua.server.namespace.demo.signals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.junit.jupiter.api.Test;

class SignalSampleTest {

  // A second subscriber or an idle interval must not change the progression of the source.
  @Test
  void readsShareTheSameHundredMillisecondGridEvenAfterAnIdlePeriod() {
    var nanos = new AtomicLong(123);
    var clock = new SignalClock(Instant.EPOCH, nanos::get);
    SignalSample first = clock.current();
    long count = assertInstanceOf(Long.class, first.counter.value().value());
    assertTrue(count > 0xffff_ffffL);

    nanos.addAndGet(99_999_999);
    assertEquals(first.counter, clock.current().counter);
    nanos.incrementAndGet();
    assertEquals(count + 1, clock.current().counter.value().value());

    nanos.addAndGet(32_150_000_000L);
    SignalSample later = clock.current();
    assertEquals(count + 322, later.counter.value().value());
    var expected = new DateTime(Instant.EPOCH.plusMillis(32_200));
    assertEquals(expected, later.sine.sourceTime());
    assertEquals(expected, later.temperature.sourceTime());
    assertEquals(expected, later.counter.sourceTime());
  }

  @Test
  void waveformsSharePhaseAndRepeatAfterTwentySeconds() {
    assertEquals(0, number(at(0).sine));
    assertEquals(100, number(at(0).cosine));
    assertEquals(100, number(at(50).sine));
    assertEquals(100, number(at(50).triangle));
    assertEquals(-100, number(at(150).triangle));
    assertEquals(100, number(at(99).square));
    assertEquals(-100, number(at(100).square));
    assertEquals(100, number(at(199).sawtooth));
    assertEquals(-100, number(at(200).sawtooth));

    for (int tick = 0; tick < 200; tick++) {
      SignalSample s = at(tick);
      SignalSample next = at(tick + 200);
      assertEquals(number(at(tick + 50).sine), number(s.cosine), 1e-10);
      assertEquals(s.sine.value(), next.sine.value());
      assertEquals(s.triangle.value(), next.triangle.value());
      assertEquals(s.square.value(), next.square.value());
      assertEquals(s.sawtooth.value(), next.sawtooth.value());
      assertEquals(tick % 100 < 20, s.pulse.value().value());
    }
  }

  @Test
  void temperatureLagsOvershootsAndSettlesInBothDirections() {
    assertEquals(75, number(at(0).setpoint));
    assertEquals(45, number(at(0).temperature));
    assertEquals(100, number(at(0).heaterOutput));
    assertTrue(number(at(50).temperature) > 78);
    assertEquals(75, number(at(119).temperature), 0.1);

    assertEquals(45, number(at(120).setpoint));
    assertEquals(75, number(at(120).temperature));
    assertEquals(0, number(at(120).heaterOutput));
    assertTrue(number(at(170).temperature) < 42);
    assertEquals(45, number(at(239).temperature), 0.1);
  }

  // A logged batch includes both heating and cooling, even if nobody reads it for several cycles.
  @Test
  void batchIdAdvancesOnlyWhenTheSetpointRises() {
    assertEquals("B-001", at(0).batchId.value().value());
    assertEquals("B-001", at(120).batchId.value().value());
    assertEquals("B-001", at(239).batchId.value().value());

    SignalSample next = at(240);
    assertEquals(75, number(next.setpoint));
    assertEquals("B-002", next.batchId.value().value());
    assertEquals(next.setpoint.sourceTime(), next.batchId.sourceTime());

    assertEquals("B-042", at(41 * 240).batchId.value().value());
    assertEquals("B-1000", at(999 * 240).batchId.value().value());
  }

  @Test
  void sensorNoiseRepeatsAndHeaterStateTracksDemandThroughoutTheCycle() {
    assertNotEquals(at(0).temperature.value(), at(0).temperatureNoisy.value());
    for (int tick = 0; tick < 240; tick++) {
      SignalSample s = at(tick);
      assertEquals(number(s.temperature), number(s.temperatureNoisy), 1.5);
      assertEquals(s.temperatureNoisy.value(), at(tick + 240).temperatureNoisy.value());
      double power = number(s.heaterOutput);
      assertTrue(power >= 0 && power <= 100);
      assertEquals(power > 0, s.heaterEnabled.value().value());
    }
  }

  // A failed sensor leaves a gap. An uncertain measurement is still available to plot.
  @Test
  void qualityWindowsRepeatAndRecoverToTheLiveWaveform() {
    for (int start : new int[] {0, 120}) {
      assertEquals(at(start + 29).cosine, at(start + 29).uncertain);
      assertEquals(
          StatusCodes.Uncertain_SensorNotAccurate, at(start + 30).uncertain.statusCode().value());
      assertEquals(at(start + 30).cosine.value(), at(start + 30).uncertain.value());
      assertTrue(at(start + 59).uncertain.statusCode().isUncertain());
      assertEquals(at(start + 60).cosine, at(start + 60).uncertain);

      assertEquals(at(start + 89).sine, at(start + 89).intermittent);
      assertEquals(
          StatusCodes.Bad_NoCommunication, at(start + 90).intermittent.statusCode().value());
      assertEquals(Variant.NULL_VALUE, at(start + 90).intermittent.value());
      assertTrue(at(start + 119).intermittent.statusCode().isBad());
      assertEquals(at(start + 120).sine, at(start + 120).intermittent);
    }
  }

  // A one-second logger should see broad peaks but can miss the short ones entirely.
  @Test
  void spikesAlternateBetweenWideAndNarrowPeaks() {
    assertEquals(80, number(at(14).spikes));
    assertTrue(number(at(15).spikes) < 15);
    assertTrue(number(at(52).spikes) < 15);
    assertEquals(100, number(at(53).spikes));
    assertEquals(100, number(at(54).spikes));
    assertTrue(number(at(55).spikes) < 15);
  }

  // Slow advertises whole percentages and a five-step cycle in its DataItem properties.
  @Test
  void slowHoldsEachWholePercentageForTenSecondsBeforeResetting() {
    double[] levels = {20, 35, 50, 65, 80, 20};
    for (int step = 0; step < levels.length; step++) {
      assertEquals(levels[step], number(at(step * 100).slow));
      assertEquals(levels[step], number(at(step * 100 + 99).slow));
    }
  }

  private static SignalSample at(long tick) {
    return new SignalSample(Instant.EPOCH, tick);
  }

  private static double number(DataValue value) {
    assertTrue(value.statusCode().isGood());
    return assertInstanceOf(Double.class, value.value().value());
  }
}
