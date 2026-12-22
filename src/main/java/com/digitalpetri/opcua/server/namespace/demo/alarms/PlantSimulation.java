package com.digitalpetri.opcua.server.namespace.demo.alarms;

import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationPhase;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import java.util.Arrays;
import java.util.List;

/**
 * The steam service shared by Automatic and Manual modes. One advance is one simulated second.
 * Commands change the current sample synchronously. Only advancing time can complete a ramp or
 * supply a second measurement after a gap.
 *
 * <p>The fragment serializes all access. The simulation owns process state only. Milo owns the
 * operator's work on each Condition, including across recovery and replay.
 */
final class PlantSimulation {

  private enum Link {
    ONLINE,
    OFFLINE,
    RESTORING
  }

  static final List<SimulationScenario> SCENARIOS =
      Arrays.stream(SimulationScenario.values()).filter(s -> s != SimulationScenario.None).toList();

  private static final int LOAD_CYCLE_SECONDS = 180;
  private static final int START_DELAY = 10;
  private static final double NORMAL_LOAD = 50.0;
  private static final double NORMAL_WINDING = 72.0;
  private static final double NORMAL_LEVEL = 70.0;
  private static final double NORMAL_DRUM = 50.0;
  private static final double MINIMUM_DRUM = 18.0;

  /** All four machines consume the same immutable sample before any alarm is evaluated. */
  record Sample(
      SimulationMode mode,
      SimulationScenario scenario,
      SimulationPhase phase,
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
      double faultFraction,
      boolean ratePending) {

    boolean commanded() {
      return scenario != SimulationScenario.FeedLoss || phase == SimulationPhase.Recovering;
    }

    boolean running() {
      return commanded()
          && !starting
          && !(scenario == SimulationScenario.PumpStall && phase != SimulationPhase.Recovering);
    }

    double vibration() {
      return running() ? 2 + (load - NORMAL_LOAD) * 0.064 : ramp(2, 0, elapsed, 10);
    }

    double bearingTemperature() {
      return scenario == SimulationScenario.CoolingLoss
          ? 55 + 30 * faultFraction
          : 55 + (winding - NORMAL_WINDING) * 5;
    }

    boolean offline() {
      return phase == SimulationPhase.Offline;
    }

    boolean sensorFailed() {
      return scenario == SimulationScenario.SensorFault && phase != SimulationPhase.Recovering;
    }

    boolean flame() {
      return scenario != SimulationScenario.FlameLoss || phase == SimulationPhase.Recovering;
    }

    boolean cpuHealthy() {
      return scenario != SimulationScenario.CpuFault || phase == SimulationPhase.Recovering;
    }

    double tankTemperature() {
      return 45 + (scenario == SimulationScenario.HeaterFault ? 8 * faultFraction : 0);
    }

    double pressure() {
      return 36
          + ripple() * 0.2
          - runback() * 3
          + (scenario == SimulationScenario.LoadRejection ? 10 * faultFraction : 0);
    }

    double outletTemperature() {
      return 300
          + ripple()
          - runback() * 6
          + (scenario == SimulationScenario.LoadRejection ? 20 * faultFraction : 0);
    }

    private double ripple() {
      // Keep the pressure and temperature limit crossings exact during load rejection.
      return scenario == SimulationScenario.LoadRejection ? 0 : Math.sin(elapsed * Math.PI / 30);
    }

    // At Low the boiler cuts demand and runs back firing before inventory stabilizes.
    private double runback() {
      return Math.clamp((20 - drum) / 2, 0, 1);
    }
  }

  private final SimulationMode mode;
  private SimulationScenario scenario = SimulationScenario.None;
  private SimulationPhase phase = SimulationPhase.Ready;
  // Losing the PLC link hides measurements but preserves the underlying scenario and phase.
  private Link link = Link.ONLINE;
  private boolean paused;
  private boolean tripped;
  private long elapsed;
  private int recoverySeconds;
  private double recoveryLoad;
  private int faultSeconds;

  private double load = NORMAL_LOAD;
  private double winding = NORMAL_WINDING;
  private double windingRate;
  private double drum = NORMAL_DRUM;
  private double level = NORMAL_LEVEL;
  private double levelRate;
  private double valve = 50.0;

  PlantSimulation(SimulationMode mode) {
    this.mode = mode;
    switch (mode) {
      case Automatic -> {
        phase = SimulationPhase.Running;
        sampleLoadCycle(0);
      }
      case Manual -> phase = SimulationPhase.Ready;
      case Off -> phase = SimulationPhase.Stopped;
    }
  }

  SimulationMode mode() {
    return mode;
  }

  boolean paused() {
    return paused;
  }

  boolean setPaused(boolean value) {
    if (mode == SimulationMode.Off) {
      return false;
    }
    paused = value;
    return true;
  }

  boolean start(SimulationScenario requested) {
    if (mode != SimulationMode.Manual
        || phase != SimulationPhase.Ready
        || link != Link.ONLINE
        || requested == SimulationScenario.None) {
      return false;
    }

    scenario = requested;
    levelRate = 0;
    windingRate = 0;
    elapsed = 0;
    phase = SimulationPhase.Running;
    sampleScenario();
    return true;
  }

  boolean resetTrip() {
    if (!tripped) {
      return false;
    }
    tripped = false;
    return true;
  }

  boolean setCommsLoss(boolean lost) {
    if (mode != SimulationMode.Manual) {
      return false;
    }
    if (lost == (link == Link.OFFLINE)) {
      return true;
    }

    if (lost) {
      boolean canHold =
          phase == SimulationPhase.Holding
              && (scenario == SimulationScenario.TankFill
                  || scenario == SimulationScenario.SensorFault);
      if (link != Link.ONLINE || (phase != SimulationPhase.Ready && !canHold)) {
        return false;
      }
      link = Link.OFFLINE;
    } else {
      // The first fresh sample is available now. A failed transmitter still supplies no level.
      link = scenario == SimulationScenario.SensorFault ? Link.ONLINE : Link.RESTORING;
    }
    return true;
  }

  boolean recover() {
    if (mode != SimulationMode.Manual || link != Link.ONLINE || tripped) {
      return false;
    }

    if (phase == SimulationPhase.Ready || phase == SimulationPhase.Recovering) {
      return true;
    }

    phase = SimulationPhase.Recovering;
    recoverySeconds = 0;
    recoveryLoad = load;
    valve = makeupPosition();
    return true;
  }

  /** Both the scheduler and Step advance one sample at a time, including intermediate limits. */
  boolean advance() {
    return !paused && advanceSecond();
  }

  boolean step() {
    return paused && advanceSecond();
  }

  private boolean advanceSecond() {
    if (mode == SimulationMode.Off || (phase == SimulationPhase.Ready && link != Link.RESTORING)) {
      return false;
    }

    double previousLevel = level;
    double previousWinding = winding;
    if (phase != SimulationPhase.Ready) {
      elapsed = Math.min(0xffff_ffffL, elapsed + 1);
    }

    if (mode == SimulationMode.Automatic) {
      elapsed %= LOAD_CYCLE_SECONDS;
      sampleLoadCycle((int) elapsed);
    } else if (link == Link.RESTORING) {
      link = Link.ONLINE;
    } else if (phase == SimulationPhase.Recovering) {
      advanceRecovery();
    } else if (phase == SimulationPhase.Running) {
      sampleScenario();
    }

    // Ready is a stationary baseline, including after an interrupted ramp.
    winding = phase == SimulationPhase.Ready ? NORMAL_WINDING : motorTemperature(previousWinding);
    windingRate = phase == SimulationPhase.Ready ? 0 : (winding - previousWinding) * 60;
    levelRate = phase == SimulationPhase.Ready ? 0 : level - previousLevel;
    return true;
  }

  // Thermal inertia limits a normal change to 2.4 °C/min, including on restart.
  // Cooling loss raises the temperature by 0.12 °C/s (7.2 °C/min) for 30 seconds.
  private double motorTemperature(double previous) {
    if (scenario == SimulationScenario.CoolingLoss) {
      return NORMAL_WINDING + faultSeconds * 0.12;
    }
    double target = NORMAL_WINDING;
    if (phase != SimulationPhase.Recovering) {
      if (load == 0) {
        target -= 0.4;
      } else if (load > 90) {
        target += (load - 90) * 0.04;
      }
    }
    return Math.clamp(target, previous - 0.04, previous + 0.04);
  }

  private void sampleScenario() {
    switch (scenario) {
      case Vibration -> {
        load = ramp(NORMAL_LOAD, 100, elapsed, 15);
        valve = makeupPosition();
        holdAt(15);
      }
      case TankFill -> {
        // Independent isolation stops the inflow even with the makeup valve stuck open.
        valve = 100;
        level = elapsed <= 30 ? NORMAL_LEVEL + elapsed * 0.5 : 85 + (elapsed - 30) / 3.0;
        holdAt(66);
      }
      case FeedLoss, PumpStall -> {
        if (elapsed == 0) {
          tripped = scenario == SimulationScenario.FeedLoss;
        }
        load = 0;
        valve = makeupPosition();
        drum = NORMAL_DRUM - elapsed;
        holdAt(32);
      }
      case TankLeak -> {
        // Isolate the leak after 15 seconds. A further flat sample clears the rate alarm.
        valve = elapsed < 15 ? 100 : 50;
        level = NORMAL_LEVEL - 2 * Math.min(elapsed, 15);
        holdAt(16);
      }
      case CoolingLoss, LoadRejection, HeaterFault -> {
        faultSeconds = (int) Math.min(elapsed, 30);
        holdAt(31);
      }
      case SensorFault, FlameLoss, CpuFault -> phase = SimulationPhase.Holding;
      case None -> throw new IllegalStateException("No running scenario");
    }
  }

  private void holdAt(int second) {
    if (elapsed == second) {
      phase = SimulationPhase.Holding;
    }
  }

  private void sampleLoadCycle(int second) {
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

    if (feedInterrupted()) {
      if (recoverySeconds >= START_DELAY) {
        load = NORMAL_LOAD;
      }

      // Steam draw continues without feed until the end of the start delay.
      if (recoverySeconds <= START_DELAY) {
        drum = Math.max(MINIMUM_DRUM, drum - 1);
      } else {
        drum = Math.min(NORMAL_DRUM, drum + 1);
      }
    } else {
      load = ramp(recoveryLoad, NORMAL_LOAD, recoverySeconds, 15);
      level = Math.clamp(NORMAL_LEVEL, level - 0.5, level + 0.5);
      faultSeconds = Math.max(0, faultSeconds - 1);
    }
    valve = makeupPosition();

    if (load == NORMAL_LOAD && level == NORMAL_LEVEL && drum == NORMAL_DRUM && faultSeconds == 0) {
      scenario = SimulationScenario.None;
      phase = SimulationPhase.Ready;
      elapsed = 0;
    }
  }

  // Makeup matches pump draw at normal level. Otherwise it drains or refills the tank.
  private double makeupPosition() {
    if (level > NORMAL_LEVEL) {
      return 0;
    }
    return level < NORMAL_LEVEL ? 100 : load;
  }

  private boolean starting() {
    return feedInterrupted()
        && phase == SimulationPhase.Recovering
        && recoverySeconds < START_DELAY;
  }

  private boolean feedInterrupted() {
    return scenario == SimulationScenario.FeedLoss || scenario == SimulationScenario.PumpStall;
  }

  private static double ramp(double from, double to, long seconds, int duration) {
    return seconds >= duration ? to : from + (to - from) * seconds / duration;
  }

  Sample sample() {
    SimulationPhase visiblePhase =
        switch (link) {
          case ONLINE -> phase;
          case OFFLINE -> SimulationPhase.Offline;
          case RESTORING -> SimulationPhase.Recovering;
        };

    boolean ratePending =
        link == Link.RESTORING
            || (scenario == SimulationScenario.SensorFault && phase == SimulationPhase.Recovering);

    return new Sample(
        mode,
        scenario,
        visiblePhase,
        elapsed,
        paused,
        nextAction(),
        load,
        winding,
        windingRate,
        tripped,
        starting(),
        drum,
        level,
        levelRate,
        valve,
        faultSeconds / 30.0,
        ratePending);
  }

  private String nextAction() {
    if (mode == SimulationMode.Off) {
      return "Call SetMode with Automatic or Manual to run the simulation.";
    }
    if (link == Link.OFFLINE) {
      return "Call SetCommsLoss(false) to restore tank measurements.";
    }
    String clock = paused ? "Paused. Call Step or SetPaused(false). " : "";
    if (mode == SimulationMode.Automatic) {
      if (elapsed < 45) return clock + "Demand falls. P-101 vibration clears at 45 s.";
      if (elapsed < 90) return clock + "Excess makeup raises TK-200 level to High at 90 s.";
      if (elapsed < 135) return clock + "Makeup stops. TK-200 level clears at 135 s.";
      return clock + "Peak demand returns. P-101 vibration reaches High at 180 s.";
    }
    if (link == Link.RESTORING) {
      return clock + "The next valid level sample restores rate quality.";
    }
    if (phase == SimulationPhase.Recovering) {
      return clock
          + (starting()
              ? "P-101 is restarting. Drum level can fall until feed returns."
              : "The plant is returning to Ready.");
    }
    if (phase == SimulationPhase.Running) {
      return clock + progression();
    }
    return switch (scenario) {
      case None -> "Call Start with a value from AvailableScenarios.";
      case Vibration -> "Call Recover to reduce pump load and vibration.";
      case TankFill -> "Call Recover to isolate makeup and drain TK-200.";
      case FeedLoss ->
          tripped
              ? "Call ResetTrip, then Recover to restore feed."
              : "Call Recover to restart P-101 and refill the drum.";
      case PumpStall -> "Call Recover to restart the stalled pump.";
      case SensorFault -> "Call Recover to repair the level transmitter.";
      case CoolingLoss -> "Call Recover to restore motor cooling.";
      case LoadRejection -> "Call Recover to restore steam demand.";
      case FlameLoss -> "Call Recover to restore pilot flame.";
      case TankLeak -> "Call Recover to restore tank inventory.";
      case HeaterFault -> "Call Recover to restore tank temperature control.";
      case CpuFault -> "Call Recover to clear the CPU diagnostic.";
    };
  }

  private String progression() {
    return switch (scenario) {
      case Vibration -> "Rising pump load drives vibration High at 12 s.";
      case TankFill -> {
        if (elapsed < 30) yield "TK-200 reaches High at 30 s.";
        if (elapsed < 60) yield "Call Recover before 60 s to prevent HighHigh.";
        yield "Independent isolation stops the rise at 97% at 66 s.";
      }
      case FeedLoss, PumpStall -> {
        if (elapsed < 30) yield "Feed stopped. Drum level reaches Low at 30 s.";
        yield "Firing runs back. Drum level stabilizes at 18% at 32 s.";
      }
      case TankLeak -> "TK-200 loses two points per second until isolation at 15 s.";
      case CoolingLoss -> "Watch winding temperature rate and bearing temperature rise.";
      case LoadRejection -> "Falling steam demand raises pressure and outlet temperature.";
      case HeaterFault -> "Watch tank temperature deviate from its setpoint.";
      default -> throw new IllegalStateException("No running scenario");
    };
  }
}
