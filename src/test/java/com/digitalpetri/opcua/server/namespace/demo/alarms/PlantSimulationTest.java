package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.namespace.demo.alarms.PlantSimulation.Phase;
import com.digitalpetri.opcua.server.namespace.demo.alarms.PlantSimulation.Sample;
import com.digitalpetri.opcua.server.namespace.demo.alarms.PlantSimulation.Scenario;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlantSimulationTest {

  private final PlantSimulation plant = new PlantSimulation();

  // A client gets four equal inspection windows. Check every sample on both sides of the
  // deadbands, including the wrap, so a new ripple cannot move a crossing by one tick.
  @Test
  void tourHasFourPredictableCrossingsPerCycle() {
    assertTrue(plant.start(Scenario.Tour));
    boolean vibration = false;
    boolean level = false;

    for (int cycle = 0; cycle < 10; cycle++) {
      for (int second = 0; second < 180; second++) {
        Sample sample = plant.sample();
        assertEquals(second, sample.elapsed());
        assertEquals(Phase.Running, sample.phase());
        assertTrue(sample.running() && sample.commanded());
        assertTrue(sample.load() >= 50 && sample.load() <= 100);
        assertEquals(2 + (sample.load() - 50) * 0.064, sample.vibration(), 1e-9);
        assertTrue(Math.abs(sample.windingRate()) < 3);
        assertTrue(sample.level() >= 70 && sample.level() <= 88);
        assertTrue(sample.levelRate() > -1.8);
        assertTrue(sample.pressure() < 42);
        assertTrue(Math.abs(sample.outletTemperature() - 300) < 15);

        vibration = sample.vibration() >= (vibration ? 4.2 : 4.5);
        level = sample.level() >= (level ? 83 : 85);
        assertEquals(second < 45, vibration, "vibration at " + second);
        assertEquals(second >= 90 && second < 135, level, "level at " + second);
        plant.advance();
      }
    }
  }

  // Independent exercise cycles used to move through every limit without client input.
  @Test
  void readyAndHeldFaultsWaitForAnOperator() {
    Sample ready = plant.sample();
    assertEquals(Phase.Ready, ready.phase());
    assertEquals(ready, advance(600));

    for (Scenario scenario :
        List.of(Scenario.Vibration, Scenario.TankFill, Scenario.FeedLoss, Scenario.SensorFault)) {
      assertTrue(plant.start(scenario));
      Sample held = advance(66);
      assertEquals(Phase.Holding, held.phase());
      for (int i = 0; i < 300; i++) {
        Sample next = advance(1);
        assertEquals(Phase.Holding, next.phase());
        assertEquals(held.vibration(), next.vibration());
        assertEquals(held.level(), next.level());
        assertEquals(held.drum(), next.drum());
        assertEquals(held.tripped(), next.tripped());
        assertEquals(held.sensorFailed(), next.sensorFailed());
      }
      assertFalse(plant.start(Scenario.Tour));
      if (held.tripped()) {
        assertTrue(plant.resetTrip(true));
      }
      assertTrue(plant.recover());
      assertEquals(ready, advance(60));
    }
  }

  @Test
  void tankRecoveryCrossesBothDeadbandsAndCanPreventHighHigh() {
    assertTrue(plant.start(Scenario.TankFill));
    assertFalse(plant.forceCommsLoss(true));
    assertEquals(85, advance(30).level());
    assertEquals(95, advance(30).level());
    assertEquals(97, advance(6).level());
    assertTrue(plant.forceCommsLoss(true));
    assertFalse(plant.recover());
    assertTrue(plant.forceCommsLoss(false));
    assertTrue(plant.sample().ratePending());
    assertFalse(plant.recover());
    assertEquals(Phase.Holding, advance(1).phase());

    assertTrue(plant.recover());
    assertEquals(93, advance(8).level());
    assertEquals(92.5, advance(1).level());
    assertEquals(83, advance(19).level());
    assertEquals(82.5, advance(1).level());
    assertEquals(Phase.Ready, advance(25).phase());

    assertTrue(plant.start(Scenario.TankFill));
    assertEquals(85, advance(30).level());
    assertTrue(plant.recover());
    assertEquals(84.5, advance(1).level());
    assertEquals(Phase.Ready, advance(29).phase());
  }

  // Releasing the latch is independent of the loss of feed. A reset must never queue for
  // the next trip, start the pump or stop the fall in drum level.
  @Test
  void feedLossRequiresExplicitResetAndRestart() {
    assertFalse(plant.resetTrip(true));
    assertTrue(plant.forceTrip(true));
    assertTrue(plant.sample().tripped());
    assertFalse(plant.recover());
    assertEquals(2, plant.sample().vibration());
    assertEquals(1, advance(5).vibration());
    assertTrue(plant.resetTrip(true));
    assertFalse(plant.sample().commanded());
    assertFalse(plant.sample().running());
    assertFalse(plant.resetTrip(true));
    assertEquals(20, advance(25).drum());
    assertEquals(18, advance(2).drum());
    assertFalse(plant.sample().tripped());

    assertTrue(plant.recover());
    assertTrue(plant.sample().commanded());
    assertFalse(advance(9).running());
    assertTrue(advance(1).running());
    assertEquals(22, advance(4).drum());
    assertEquals(23, advance(1).drum());
    assertEquals(Phase.Ready, advance(27).phase());
  }

  // A sudden motor stop or restart is not a winding temperature rate alarm.
  @Test
  void motorCoolsDuringATripAndWarmsWithoutARateSpike() {
    assertTrue(plant.forceTrip(true));
    assertEquals(72, plant.sample().winding());
    assertTrue(advance(32).winding() < 72);
    assertTrue(plant.resetTrip(true));
    assertTrue(plant.recover());
    for (int second = 1; second <= 42; second++) {
      Sample sample = advance(1);
      assertTrue(Math.abs(sample.windingRate()) < 3);
      assertEquals(second < 10, sample.starting());
    }
    assertEquals(72, plant.sample().winding());
  }

  // Repeated clears and pause commands must not count as the second measurement.
  @Test
  void linkRestorationAtReadyWaitsForANewSample() {
    assertTrue(plant.forceCommsLoss(true));
    assertTrue(plant.forceCommsLoss(true));
    assertFalse(plant.start(Scenario.FeedLoss));
    assertTrue(plant.forceCommsLoss(false));
    assertTrue(plant.forceCommsLoss(false));
    assertTrue(plant.sample().ratePending());
    assertFalse(plant.forceCommsLoss(true));
    plant.setPaused(true);
    assertTrue(advance(10).ratePending());
    plant.setPaused(false);
    assertEquals(Phase.Ready, advance(1).phase());
    assertFalse(plant.sample().ratePending());
    assertEquals(0, plant.sample().levelRate());
  }

  @Test
  void pauseFreezesSamplingAndRepeatedRecoveryResumesTheSameRamp() {
    assertTrue(plant.start(Scenario.Vibration));
    assertEquals(5.2, advance(15).vibration());
    assertTrue(plant.recover());
    advance(5);
    plant.setPaused(true);
    Sample paused = plant.sample();
    assertFalse(plant.forceTrip(false));
    assertFalse(plant.resetTrip(true));
    assertFalse(plant.forceCommsLoss(false));
    assertFalse(plant.start(Scenario.TankFill));
    assertEquals(paused, advance(120));
    assertTrue(plant.recover());
    assertEquals(Phase.Recovering, advance(9).phase());
    assertEquals(Phase.Ready, advance(1).phase());
  }

  // Recovery may interrupt either part of the shared cycle. Restart must produce the
  // same samples regardless of the previous load, tank draw or time spent at Ready.
  @Test
  void interruptedTourCanBeReplayedFromReady() {
    List<Sample> first = tourSamples(113);
    assertTrue(plant.recover());
    assertEquals(Phase.Ready, advance(36).phase());
    assertEquals(first, tourSamples(113));
  }

  private List<Sample> tourSamples(int count) {
    assertTrue(plant.start(Scenario.Tour));
    var samples = new ArrayList<Sample>();
    for (int i = 0; i < count; i++) {
      samples.add(plant.sample());
      plant.advance();
    }
    return samples;
  }

  private Sample advance(int seconds) {
    for (int i = 0; i < seconds; i++) {
      plant.advance();
    }
    return plant.sample();
  }
}
