package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.ushort;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits;
import org.eclipse.milo.opcua.sdk.server.Session;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.conditions.ConditionBranch;
import org.eclipse.milo.opcua.sdk.server.conditions.DiscreteAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveRateOfChangeAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.TripAlarm;
import org.eclipse.milo.opcua.sdk.server.methods.AbstractMethodInvocationHandler.InvocationContext;
import org.eclipse.milo.opcua.sdk.server.model.variables.AnalogItemTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.structured.Range;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** P-101 reports the motor, pump load, vibration and command feedback. */
final class PumpModel implements EquipmentModel {

  static final String NAME = "P-101";

  static final String BEARING_TEMPERATURE = "BearingTemperature";
  static final String VIBRATION = "Vibration";
  static final String WINDING_TEMPERATURE = "WindingTemperature";
  static final String OVERLOAD_TRIP = "OverloadTrip";
  static final String RUNNING_STATE = "RunningState";
  static final String COMMANDED_STATE = "CommandedState";
  static final String ACK_LOG = "AckLog";

  static final String BEARING_TEMPERATURE_ALARM = "BearingTemperatureAlarm";
  static final String VIBRATION_ALARM = "VibrationAlarm";
  static final String WINDING_TEMPERATURE_ALARM = "WindingTemperatureAlarm";
  static final String OVERLOAD_TRIP_ALARM = "OverloadTripAlarm";
  static final String COMMANDED_STATE_ALARM = "CommandedStateAlarm";

  /** How many operator actions the AckLog retains. */
  private static final int ACK_LOG_ENTRIES = 20;

  private final AnalogItemTypeNode bearingTemperature;
  private final AnalogItemTypeNode vibration;
  private final AnalogItemTypeNode windingTemperature;
  private final UaVariableNode overloadTrip;
  private final UaVariableNode runningState;
  private final UaVariableNode commandedState;
  private final UaVariableNode ackLog;
  private final UaVariableNode load;

  private final ExclusiveLevelAlarm bearingTemperatureAlarm;
  private final NonExclusiveLevelAlarm vibrationAlarm;
  private final ExclusiveRateOfChangeAlarm windingTemperatureAlarm;
  private final TripAlarm overloadTripAlarm;
  private final DiscreteAlarm commandedStateAlarm;

  private final AlarmNodeFactory factory;

  PumpModel(AlarmNodeFactory factory, UaObjectNode areaNode) throws UaException {
    this.factory = factory;

    UaObjectNode node = factory.equipmentNode(areaNode, NAME);
    NodeId id = node.getNodeId();

    load =
        factory.analogVariable(
            id, "Load", CefactEngineeringUnits.CODE_P1, new Range(0.0, 100.0), 50.0);

    bearingTemperature =
        factory.analogVariable(
            id, BEARING_TEMPERATURE, CefactEngineeringUnits.CODE_CEL, new Range(0.0, 150.0), 55.0);
    vibration =
        factory.analogVariable(
            id, VIBRATION, CefactEngineeringUnits.CODE_C16, new Range(0.0, 20.0), 2.0);
    windingTemperature =
        factory.analogVariable(
            id, WINDING_TEMPERATURE, CefactEngineeringUnits.CODE_CEL, new Range(0.0, 200.0), 72.0);
    overloadTrip = factory.booleanVariable(id, OVERLOAD_TRIP, false);
    runningState = factory.booleanVariable(id, RUNNING_STATE, true);
    commandedState = factory.booleanVariable(id, COMMANDED_STATE, true);
    ackLog = factory.stringVariable(id, ACK_LOG, "");

    bearingTemperatureAlarm =
        ExclusiveLevelAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        BEARING_TEMPERATURE_ALARM,
                        "Bearing Temperature",
                        bearingTemperature.getNodeId(),
                        ConditionClass.PROCESS,
                        500)
                    .highLimit(80.0, ushort(500))
                    .highHighLimit(95.0, ushort(800)));

    // ISO 10816 zone boundaries for a small pump set: 4.5 mm/s leaves the acceptable zone, 7.1 mm/s
    // is unacceptable. Shelving lets an operator silence a known-bad bearing during a planned run.
    vibrationAlarm =
        NonExclusiveLevelAlarm.create(
            factory.nodeContext(),
            builder -> {
              builder.highDeadband(0.3);

              factory
                  .condition(
                      builder,
                      node,
                      VIBRATION_ALARM,
                      "Vibration",
                      vibration.getNodeId(),
                      ConditionClass.MAINTENANCE,
                      500)
                  .highLimit(4.5, ushort(500))
                  .highHighLimit(7.1, ushort(800))
                  .withShelving(Duration.ofMinutes(30));
            });

    windingTemperatureAlarm =
        ExclusiveRateOfChangeAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        WINDING_TEMPERATURE_ALARM,
                        "Winding Temperature Rate of Change",
                        windingTemperature.getNodeId(),
                        ConditionClass.PROCESS,
                        600)
                    .highLimit(5.0)
                    .engineeringUnits(CefactEngineeringUnits.CODE_H13));

    overloadTripAlarm =
        TripAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        OVERLOAD_TRIP_ALARM,
                        "Motor M-101 Overload Trip",
                        overloadTrip.getNodeId(),
                        ConditionClass.SYSTEM,
                        800)
                    .withConfirm());

    commandedStateAlarm =
        DiscreteAlarm.create(
            factory.nodeContext(),
            builder ->
                factory.condition(
                    builder,
                    node,
                    COMMANDED_STATE_ALARM,
                    "Commanded State Mismatch",
                    runningState.getNodeId(),
                    ConditionClass.SYSTEM,
                    400));

    factory.configureActions(
        bearingTemperatureAlarm, "Check bearing lubrication and pump loading.");
    factory.configureActions(vibrationAlarm, "Reduce pump load and check vibration.");
    factory.configureActions(windingTemperatureAlarm, "Check motor cooling and load.");
    factory.configureActions(
        overloadTripAlarm,
        "Check the overload, reset the trip and restore feed.",
        new AckLogInterceptor());
    factory.configureActions(commandedStateAlarm, "Check the motor starter and running feedback.");
  }

  @Override
  public List<Condition> conditions() {
    return List.of(
        bearingTemperatureAlarm,
        vibrationAlarm,
        windingTemperatureAlarm,
        overloadTripAlarm,
        commandedStateAlarm);
  }

  @Override
  public void publish(PlantSimulation.Sample sample) {
    factory.setValue(load, Variant.ofDouble(sample.load()));
    factory.setValue(commandedState, Variant.ofBoolean(sample.commanded()));
    factory.setValue(runningState, Variant.ofBoolean(sample.running()));
    factory.setValue(overloadTrip, Variant.ofBoolean(sample.tripped()));
    factory.setValue(vibration, Variant.ofDouble(sample.vibration()));
    factory.setValue(bearingTemperature, Variant.ofDouble(sample.bearingTemperature()));
    factory.setValue(windingTemperature, Variant.ofDouble(sample.winding()));
  }

  @Override
  public void evaluate(PlantSimulation.Sample sample) {
    overloadTripAlarm.setActive(sample.tripped());
    vibrationAlarm.evaluate(sample.vibration());
    bearingTemperatureAlarm.evaluate(sample.bearingTemperature());
    windingTemperatureAlarm.evaluate(sample.windingRate());
    commandedStateAlarm.setActive(!sample.starting() && sample.commanded() != sample.running());
  }

  /**
   * Appends the acknowledging or confirming client's user id to the pump's AckLog Variable, then
   * lets the SDK apply its default semantics. A real system would write an audit trail here.
   */
  private class AckLogInterceptor extends AlarmNodeFactory.OperatorActions {
    AckLogInterceptor() {
      super(factory);
    }

    @Override
    @NullMarked
    public Outcome onAcknowledge(
        InvocationContext context, ConditionBranch branch, @Nullable LocalizedText comment) {

      append("Acknowledge", context);
      return Outcome.PROCEED;
    }

    @Override
    @NullMarked
    public Outcome onConfirm(
        InvocationContext context, ConditionBranch branch, @Nullable LocalizedText comment) {

      append("Confirm", context);
      return Outcome.PROCEED;
    }

    private void append(String method, InvocationContext context) {
      String user = context.getSession().map(Session::getClientUserId).orElse("anonymous");
      String previous =
          ackLog.getValue().getValue().getValue() instanceof String value ? value : "";

      // Bounded: an unattended demo server acknowledges this alarm indefinitely, and an
      // append-only String would grow without limit and be republished in full every time.
      var entries = new ArrayList<String>();
      if (!previous.isEmpty()) {
        entries.addAll(List.of(previous.split(";", -1)));
      }
      entries.add("%s:%s".formatted(method, user));

      List<String> retained =
          entries.size() > ACK_LOG_ENTRIES
              ? entries.subList(entries.size() - ACK_LOG_ENTRIES, entries.size())
              : entries;

      factory.setValue(ackLog, Variant.ofString(String.join(";", retained)));
    }
  }
}
