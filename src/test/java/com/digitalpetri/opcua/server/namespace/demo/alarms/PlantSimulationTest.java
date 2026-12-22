package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.namespace.demo.alarms.PlantSimulation.Sample;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationPhase;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlantSimulationTest {

  private final PlantSimulation plant = new PlantSimulation(SimulationMode.Manual);

  // A client gets four equal inspection windows. Check every sample on both sides of the
  // deadbands, including the wrap, so a new ripple cannot move a crossing by one tick.
  @Test
  void automaticModeHasFourPredictableCrossingsPerCycle() {
    var automatic = new PlantSimulation(SimulationMode.Automatic);
    boolean vibration = false;
    boolean level = false;

    for (int cycle = 0; cycle < 10; cycle++) {
      for (int second = 0; second < 180; second++) {
        Sample sample = automatic.sample();
        assertEquals(second, sample.elapsed());
        assertEquals(SimulationPhase.Running, sample.phase());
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
        automatic.advance();
      }
    }
  }

  // Independent exercise cycles used to move through every limit without client input.
  @Test
  void readyAndHeldFaultsWaitForAnOperator() {
    Sample ready = plant.sample();
    assertEquals(SimulationPhase.Ready, ready.phase());
    assertEquals(ready, advance(600));

    for (SimulationScenario scenario : PlantSimulation.SCENARIOS) {
      assertTrue(plant.start(scenario));
      Sample held = advance(66);
      assertEquals(SimulationPhase.Holding, held.phase());
      for (int i = 0; i < 300; i++) {
        Sample next = advance(1);
        assertEquals(SimulationPhase.Holding, next.phase());
        assertEquals(held.vibration(), next.vibration());
        assertEquals(held.level(), next.level());
        assertEquals(held.drum(), next.drum());
        assertEquals(held.tripped(), next.tripped());
        assertEquals(held.sensorFailed(), next.sensorFailed());
      }
      assertFalse(plant.start(SimulationScenario.Vibration));
      if (held.tripped()) {
        assertTrue(plant.resetTrip());
      }
      assertTrue(plant.recover());
      assertEquals(ready, advance(60));
    }
  }

  @Test
  void tankRecoveryCrossesBothDeadbandsAndCanPreventHighHigh() {
    assertTrue(plant.start(SimulationScenario.TankFill));
    assertFalse(plant.setCommsLoss(true));
    assertEquals(85, advance(30).level());
    assertEquals(95, advance(30).level());
    assertEquals(97, advance(6).level());
    assertTrue(plant.setCommsLoss(true));
    assertFalse(plant.recover());
    assertTrue(plant.setCommsLoss(false));
    assertTrue(plant.sample().ratePending());
    assertFalse(plant.recover());
    assertEquals(SimulationPhase.Holding, advance(1).phase());

    assertTrue(plant.recover());
    assertEquals(93, advance(8).level());
    assertEquals(92.5, advance(1).level());
    assertEquals(83, advance(19).level());
    assertEquals(82.5, advance(1).level());
    assertEquals(SimulationPhase.Ready, advance(25).phase());

    assertTrue(plant.start(SimulationScenario.TankFill));
    assertEquals(85, advance(30).level());
    assertTrue(plant.recover());
    assertEquals(84.5, advance(1).level());
    assertEquals(SimulationPhase.Ready, advance(29).phase());
  }

  // Releasing the latch is independent of the loss of feed. A reset must never queue for
  // the next trip, start the pump or stop the fall in drum level.
  @Test
  void feedLossRequiresExplicitResetAndRestart() {
    assertFalse(plant.resetTrip());
    assertTrue(plant.start(SimulationScenario.FeedLoss));
    assertTrue(plant.sample().tripped());
    assertFalse(plant.recover());
    assertEquals(2, plant.sample().vibration());
    assertEquals(1, advance(5).vibration());
    assertTrue(plant.resetTrip());
    assertFalse(plant.sample().commanded());
    assertFalse(plant.sample().running());
    assertFalse(plant.resetTrip());
    assertEquals(20, advance(25).drum());
    assertEquals(18, advance(2).drum());
    assertFalse(plant.sample().tripped());

    assertTrue(plant.recover());
    assertTrue(plant.sample().commanded());
    assertFalse(advance(9).running());
    assertTrue(advance(1).running());
    assertEquals(22, advance(4).drum());
    assertEquals(23, advance(1).drum());
    assertEquals(SimulationPhase.Ready, advance(27).phase());
  }

  // Steam draw does not stop when an operator asks for a restart. Recovering just above Low
  // must not avoid the alarm while the pump is still stopped.
  @Test
  void drumKeepsFallingUntilTheRestartedPumpSuppliesFeed() {
    assertTrue(plant.start(SimulationScenario.PumpStall));
    assertEquals(35, advance(15).drum());
    assertTrue(plant.recover());
    assertEquals(26, advance(9).drum());
    assertFalse(plant.sample().running());
    assertEquals(25, advance(1).drum());
    assertTrue(plant.sample().running());
    assertEquals(26, advance(1).drum());
    assertEquals(SimulationPhase.Ready, advance(24).phase());

    assertTrue(plant.start(SimulationScenario.PumpStall));
    assertEquals(21, advance(29).drum());
    assertTrue(plant.recover());
    assertEquals(18, advance(10).drum(), "The steam load cut must still limit the fall");
  }

  // Both readings are published. A flat tank level is only believable if makeup equals draw.
  @Test
  void makeupMatchesPumpLoadWheneverAnIncidentLeavesTankLevelSteady() {
    for (SimulationScenario scenario :
        List.of(
            SimulationScenario.Vibration,
            SimulationScenario.FeedLoss,
            SimulationScenario.PumpStall)) {
      assertTrue(plant.start(scenario));
      assertMakeupMatchesLoad(40);
      plant.resetTrip();
      assertTrue(plant.recover());
      assertMakeupMatchesLoad(60);
      assertEquals(SimulationPhase.Ready, plant.sample().phase());
    }
  }

  private void assertMakeupMatchesLoad(int seconds) {
    for (int second = 0; second <= seconds; second++) {
      Sample sample = plant.sample();
      assertEquals(70, sample.level());
      assertEquals(sample.load(), sample.valve(), sample.scenario() + " at " + second);
      plant.advance();
    }
  }

  // A sudden motor stop or restart is not a winding temperature rate alarm.
  @Test
  void motorCoolsDuringATripAndWarmsWithoutARateSpike() {
    assertTrue(plant.start(SimulationScenario.FeedLoss));
    assertEquals(72, plant.sample().winding());
    assertTrue(advance(32).winding() < 72);
    assertTrue(plant.resetTrip());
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
    assertTrue(plant.setCommsLoss(true));
    assertTrue(plant.setCommsLoss(true));
    assertFalse(plant.start(SimulationScenario.FeedLoss));
    assertTrue(plant.setCommsLoss(false));
    assertTrue(plant.setCommsLoss(false));
    assertTrue(plant.sample().ratePending());
    assertFalse(plant.setCommsLoss(true));
    plant.setPaused(true);
    assertTrue(advance(10).ratePending());
    plant.setPaused(false);
    assertEquals(SimulationPhase.Ready, advance(1).phase());
    assertFalse(plant.sample().ratePending());
    assertEquals(0, plant.sample().levelRate());
  }

  @Test
  void pauseFreezesSamplingAndRepeatedRecoveryResumesTheSameRamp() {
    assertTrue(plant.start(SimulationScenario.Vibration));
    assertEquals(5.2, advance(15).vibration());
    assertTrue(plant.recover());
    advance(5);
    plant.setPaused(true);
    Sample paused = plant.sample();
    assertFalse(plant.resetTrip());
    assertFalse(plant.start(SimulationScenario.TankFill));
    assertEquals(paused, advance(120));
    assertTrue(plant.recover());
    assertEquals(paused, advance(1));
    assertTrue(plant.step());
    assertTrue(plant.setPaused(false));
    assertEquals(SimulationPhase.Recovering, advance(8).phase());
    assertEquals(SimulationPhase.Ready, advance(1).phase());
  }

  // Step must reproduce every sample of the public cycle across the timer wrap.
  @Test
  void steppingAndScheduledTicksProduceTheSameSamplesAcrossCycles() {
    var automatic = new PlantSimulation(SimulationMode.Automatic);
    var stepped = new PlantSimulation(SimulationMode.Automatic);
    assertFalse(automatic.step());
    assertFalse(automatic.start(SimulationScenario.Vibration));
    for (int i = 0; i < 400; i++) {
      assertTrue(stepped.setPaused(true));
      assertFalse(stepped.advance());
      assertTrue(stepped.step());
      assertTrue(stepped.setPaused(false));
      assertTrue(automatic.advance());
      assertEquals(automatic.sample(), stepped.sample());
    }
  }

  // Off keeps the plant browsable at healthy inputs without starting new incidents.
  @Test
  void offParksAtHealthyReadingsAndRejectsProcessCommands() {
    var off = new PlantSimulation(SimulationMode.Off);
    Sample parked = off.sample();
    assertEquals(SimulationPhase.Stopped, parked.phase());
    assertEquals(70, parked.level());
    assertEquals(2, parked.vibration());
    assertFalse(off.advance());
    assertFalse(off.step());
    assertFalse(off.setPaused(true));
    assertFalse(off.start(SimulationScenario.FeedLoss));
    assertFalse(off.setCommsLoss(true));
    assertFalse(off.recover());
    assertEquals(parked, off.sample());
  }

  private Sample advance(int seconds) {
    for (int i = 0; i < seconds; i++) {
      plant.advance();
    }
    return plant.sample();
  }
}
