package com.digitalpetri.opcua.server.namespace.demo.alarms;

import java.util.Arrays;
import java.util.List;

/**
 * The steam service shared by the tour and manual profiles. One advance is one simulated second.
 * Commands change the current sample synchronously. Only advancing time can complete a ramp or
 * supply a second measurement after a gap.
 *
 * <p>The fragment serializes all access. The simulation owns process state only. Milo owns the
 * operator's work on each Condition, including across recovery and replay.
 */
final class PlantSimulation {

  // These names are also the case-sensitive strings exposed to clients.
  enum Scenario {
    None,
    Vibration,
    TankFill,
    FeedLoss,
    SensorFault,
    Tour
  }

  enum Phase {
    Ready,
    Running,
    Holding,
    Offline,
    Recovering
  }

  private enum Link {
    ONLINE,
    OFFLINE,
    RESTORING
  }

  static final List<String> SCENARIOS =
      Arrays.stream(Scenario.values()).filter(s -> s != Scenario.None).map(Enum::name).toList();

  private static final int TOUR_SECONDS = 180;
  private static final int START_DELAY = 10;
  private static final double NORMAL_LOAD = 50.0;
  private static final double NORMAL_WINDING = 72.0;
  private static final double NORMAL_LEVEL = 70.0;
  private static final double NORMAL_DRUM = 50.0;

  /** All four machines consume the same immutable sample before any alarm is evaluated. */
  record Sample(
      Scenario scenario,
      Phase phase,
      long elapsed,
      boolean paused,
      String nextAction,
      double load,
      double winding,
      double windingRate,
      boolean tripped,
      boolean starting,
      double drum,
      double level,
      double levelRate,
      double valve,
      boolean ratePending) {

    boolean commanded() {
      return scenario != Scenario.FeedLoss || phase == Phase.Recovering;
    }

    boolean running() {
      return commanded() && !starting;
    }

    double vibration() {
      return running() ? 2 + (load - NORMAL_LOAD) * 0.064 : ramp(2, 0, elapsed, 10);
    }

    double bearingTemperature() {
      return 55 + (winding - NORMAL_WINDING) * 5;
    }

    boolean offline() {
      return phase == Phase.Offline;
    }

    boolean sensorFailed() {
      return scenario == Scenario.SensorFault && phase != Phase.Recovering;
    }

    double pressure() {
      return 36 + ripple() * 0.2 - runback() * 3;
    }

    double outletTemperature() {
      return 300 + ripple() - runback() * 6;
    }

    private double ripple() {
      return Math.sin(elapsed * Math.PI / 30);
    }

    // At Low the boiler cuts demand and runs back firing before inventory stabilizes.
    private double runback() {
      return Math.clamp((20 - drum) / 2, 0, 1);
    }
  }

  private Scenario scenario = Scenario.None;
  private Phase phase = Phase.Ready;
  // Losing the PLC link hides measurements but preserves the underlying scenario and phase.
  private Link link = Link.ONLINE;
  private boolean paused;
  private boolean tripped;
  private long elapsed;
  private int recoverySeconds;
  private double recoveryLoad;

  private double load = NORMAL_LOAD;
  private double winding = NORMAL_WINDING;
  private double windingRate;
  private double drum = NORMAL_DRUM;
  private double level = NORMAL_LEVEL;
  private double levelRate;
  private double valve = 50.0;

  boolean start(Scenario requested) {
    if (paused || phase != Phase.Ready || link != Link.ONLINE || requested == Scenario.None) {
      return false;
    }

    scenario = requested;
    levelRate = 0;
    windingRate = 0;
    elapsed = 0;
    phase = Phase.Running;
    sampleScenario();
    return true;
  }

  boolean setPaused(boolean value) {
    paused = value;
    return true;
  }

  boolean forceTrip(boolean value) {
    return !paused && (!value || start(Scenario.FeedLoss));
  }

  boolean resetTrip(boolean value) {
    if (paused || (value && !tripped)) {
      return false;
    }
    if (value) {
      tripped = false;
    }
    return true;
  }

  boolean forceCommsLoss(boolean lost) {
    if (paused) {
      return false;
    }
    if (lost == (link == Link.OFFLINE)) {
      return true;
    }

    if (lost) {
      boolean canHold =
          phase == Phase.Holding
              && (scenario == Scenario.TankFill || scenario == Scenario.SensorFault);
      if (link != Link.ONLINE || (phase != Phase.Ready && !canHold)) {
        return false;
      }
      link = Link.OFFLINE;
    } else {
      // The first fresh sample is available now. A failed transmitter still supplies no level.
      link = scenario == Scenario.SensorFault ? Link.ONLINE : Link.RESTORING;
    }
    return true;
  }

  boolean recover() {
    if (link != Link.ONLINE || tripped) {
      return false;
    }

    paused = false;
    if (phase == Phase.Ready || phase == Phase.Recovering) {
      return true;
    }

    phase = Phase.Recovering;
    recoverySeconds = 0;
    recoveryLoad = load;
    valve = level > NORMAL_LEVEL ? 0.0 : 50.0;
    return true;
  }

  /** Returns false while paused, when the UA bindings must keep the last sample. */
  boolean advance() {
    if (paused) {
      return false;
    }

    double previousLevel = level;
    if (phase != Phase.Ready) {
      elapsed = Math.min(0xffff_ffffL, elapsed + 1);
    }

    if (link == Link.RESTORING) {
      link = Link.ONLINE;
    } else if (phase == Phase.Recovering) {
      advanceRecovery();
    } else if (phase == Phase.Running) {
      sampleScenario();
    }
    levelRate = level - previousLevel;
    advanceMotorTemperature();
    return true;
  }

  // Heat up under sustained high load and cool down when stopped. Thermal inertia
  // limits a step to 0.04 °C (2.4 °C/min), including the first sample after a restart.
  private void advanceMotorTemperature() {
    double target = NORMAL_WINDING;
    if (phase != Phase.Recovering) {
      if (load == 0) {
        target -= 0.4;
      } else if (load > 90) {
        target += (load - 90) * 0.04;
      }
    }

    double previous = winding;
    winding = Math.clamp(target, previous - 0.04, previous + 0.04);
    windingRate = (winding - previous) * 60;
  }

  private void sampleScenario() {
    switch (scenario) {
      case Tour -> {
        elapsed %= TOUR_SECONDS;
        sampleTour((int) elapsed);
      }
      case Vibration -> {
        load = ramp(NORMAL_LOAD, 100, elapsed, 15);
        if (elapsed == 15) {
          phase = Phase.Holding;
        }
      }
      case TankFill -> {
        // Independent isolation stops the inflow even with the makeup valve stuck open.
        valve = 100;
        level = elapsed <= 30 ? NORMAL_LEVEL + elapsed * 0.5 : 85 + (elapsed - 30) / 3.0;
        if (elapsed == 66) {
          phase = Phase.Holding;
        }
      }
      case FeedLoss -> {
        if (elapsed == 0) {
          tripped = true;
        }
        load = 0;
        drum = NORMAL_DRUM - elapsed;
        if (elapsed == 32) {
          phase = Phase.Holding;
        }
      }
      case SensorFault -> phase = Phase.Holding;
      case None -> throw new IllegalStateException("No running scenario");
    }
  }

  private void sampleTour(int second) {
    // At 50% load the pump runs at 2 mm/s. At peak load it reaches 5.2 mm/s.
    // The two intermediate loads put the samples at 4.5 and 4.1 mm/s respectively.
    double highLoad = 89.0625;
    double reducedLoad = 82.8125;
    if (second < 10) {
      load = ramp(highLoad, 100, second, 10);
    } else if (second < 35) {
      load = 100;
    } else if (second < 45) {
      load = ramp(100, reducedLoad, second - 35, 10);
    } else if (second < 160) {
      load = ramp(reducedLoad, NORMAL_LOAD, second - 45, 10);
    } else {
      load = ramp(NORMAL_LOAD, highLoad, second - 160, 20);
    }

    // Makeup initially tracks demand, then lags falling draw. Isolation and continued
    // draw lower the inventory before the next demand peak.
    if (second < 45) {
      valve = load;
      level = NORMAL_LEVEL;
    } else if (second < 100) {
      valve = 90;
      level = second < 90 ? ramp(NORMAL_LEVEL, 85, second - 45, 45) : ramp(85, 88, second - 90, 10);
    } else if (second < 120) {
      valve = NORMAL_LOAD;
      level = 88;
    } else {
      valve = 0;
      level =
          second < 135
              ? ramp(88, 82.8, second - 120, 15)
              : ramp(82.8, NORMAL_LEVEL, second - 135, 45);
    }
  }

  private void advanceRecovery() {
    recoverySeconds++;

    if (scenario == Scenario.FeedLoss) {
      if (recoverySeconds < START_DELAY) {
        return;
      }
      load = NORMAL_LOAD;
      if (recoverySeconds > START_DELAY) {
        drum = Math.min(NORMAL_DRUM, drum + 1);
      }
    } else {
      load = ramp(recoveryLoad, NORMAL_LOAD, recoverySeconds, 15);
      level = Math.max(NORMAL_LEVEL, level - 0.5);
    }

    if (load == NORMAL_LOAD && level == NORMAL_LEVEL && drum == NORMAL_DRUM) {
      scenario = Scenario.None;
      phase = Phase.Ready;
      elapsed = 0;
      valve = 50;
    }
  }

  private static double ramp(double from, double to, long seconds, int duration) {
    return seconds >= duration ? to : from + (to - from) * seconds / duration;
  }

  Sample sample() {
    Phase visiblePhase =
        switch (link) {
          case ONLINE -> phase;
          case OFFLINE -> Phase.Offline;
          case RESTORING -> Phase.Recovering;
        };

    boolean starting =
        scenario == Scenario.FeedLoss && phase == Phase.Recovering && recoverySeconds < START_DELAY;
    boolean ratePending =
        link == Link.RESTORING || (scenario == Scenario.SensorFault && phase == Phase.Recovering);

    return new Sample(
        scenario,
        visiblePhase,
        elapsed,
        paused,
        nextAction(),
        load,
        winding,
        windingRate,
        tripped,
        starting,
        drum,
        level,
        levelRate,
        valve,
        ratePending);
  }

  private String nextAction() {
    if (paused) {
      return "Call SetPaused(false) to resume.";
    }
    if (link == Link.OFFLINE) {
      return "Clear PLC-01.ForceCommsLoss to restore tank measurements.";
    }
    if (link == Link.RESTORING) {
      return "Wait for a second valid level sample.";
    }
    if (phase == Phase.Recovering) {
      return "Wait for the plant to return to Ready.";
    }

    return switch (scenario) {
      case None -> "Call Start with a name from AvailableScenarios.";
      case Vibration -> "Call Recover to reduce pump load and vibration.";
      case TankFill -> "Call Recover to isolate makeup and drain TK-200.";
      case FeedLoss ->
          tripped
              ? "Write P-101.ResetTrip, then call Recover to restore feed."
              : "Call Recover to restart P-101 and refill the drum.";
      case SensorFault -> "Call Recover to repair the level transmitter.";
      case Tour -> {
        if (elapsed < 45) yield "Demand falls. P-101 vibration clears at 45 s.";
        if (elapsed < 90) yield "Excess makeup raises TK-200 level to High at 90 s.";
        if (elapsed < 135) yield "Makeup stops. TK-200 level clears at 135 s.";
        yield "Peak demand returns. P-101 vibration reaches High at 180 s.";
      }
    };
  }
}
