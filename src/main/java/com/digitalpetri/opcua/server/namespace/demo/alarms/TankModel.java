package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static com.digitalpetri.opcua.server.namespace.demo.alarms.AlarmNodeFactory.badValue;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.ushort;

import java.time.Duration;
import java.util.List;
import org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.conditions.InstrumentDiagnosticAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveDeviationAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveRateOfChangeAlarm;
import org.eclipse.milo.opcua.sdk.server.model.variables.AnalogItemTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.structured.Range;

/** TK-200 reports makeup water conditions and transmitter health through PLC-01. */
final class TankModel implements EquipmentModel {

  static final String NAME = "TK-200";

  static final String LEVEL = "Level";
  static final String TEMPERATURE = "Temperature";
  static final String TEMPERATURE_SETPOINT = "TemperatureSetpoint";
  static final String TRANSMITTER_HEALTHY = "LevelTransmitterHealthy";
  static final String TRANSMITTER_NORMAL_STATE = "LevelTransmitterNormalState";

  static final String LEVEL_ALARM = "LevelAlarm";
  static final String LEVEL_RATE_ALARM = "LevelRateAlarm";
  static final String TEMPERATURE_ALARM = "TemperatureAlarm";
  static final String TRANSMITTER_ALARM = "LevelTransmitterAlarm";

  private static final StatusCode SENSOR_FAILURE = StatusCode.of(StatusCodes.Bad_SensorFailure);
  private static final StatusCode COMMUNICATION_ERROR =
      StatusCode.of(StatusCodes.Bad_CommunicationError);
  private static final StatusCode NO_COMMUNICATION = StatusCode.of(StatusCodes.Bad_NoCommunication);
  private static final StatusCode WAITING_FOR_INITIAL_DATA =
      StatusCode.of(StatusCodes.Bad_WaitingForInitialData);

  private static final double DEFAULT_TEMPERATURE_SETPOINT = 45.0;

  private final AnalogItemTypeNode level;
  private final AnalogItemTypeNode temperature;
  private final UaVariableNode transmitterHealthy;
  private final UaVariableNode makeupValve;

  private final NonExclusiveLevelAlarm levelAlarm;
  private final NonExclusiveRateOfChangeAlarm levelRateAlarm;
  private final NonExclusiveDeviationAlarm temperatureAlarm;
  private final InstrumentDiagnosticAlarm transmitterAlarm;

  private final AlarmNodeFactory factory;

  TankModel(AlarmNodeFactory factory, UaObjectNode areaNode) throws UaException {
    this.factory = factory;

    UaObjectNode node = factory.equipmentNode(areaNode, NAME);
    NodeId id = node.getNodeId();

    makeupValve =
        factory.analogVariable(
            id, "MakeupValvePosition", CefactEngineeringUnits.CODE_P1, new Range(0.0, 100.0), 50.0);

    level =
        factory.analogVariable(
            id, LEVEL, CefactEngineeringUnits.CODE_P1, new Range(0.0, 100.0), 70.0);
    temperature =
        factory.analogVariable(
            id,
            TEMPERATURE,
            CefactEngineeringUnits.CODE_CEL,
            new Range(0.0, 100.0),
            DEFAULT_TEMPERATURE_SETPOINT);
    AnalogItemTypeNode temperatureSetpoint =
        factory.analogVariable(
            id,
            TEMPERATURE_SETPOINT,
            CefactEngineeringUnits.CODE_CEL,
            new Range(0.0, 100.0),
            DEFAULT_TEMPERATURE_SETPOINT);
    transmitterHealthy = factory.booleanVariable(id, TRANSMITTER_HEALTHY, true);
    UaVariableNode transmitterNormalState =
        factory.booleanVariable(id, TRANSMITTER_NORMAL_STATE, true);

    levelAlarm =
        NonExclusiveLevelAlarm.create(
            factory.nodeContext(),
            builder -> {
              builder.highDeadband(2.0).highHighDeadband(2.0);

              factory
                  .condition(
                      builder,
                      node,
                      LEVEL_ALARM,
                      "Level",
                      level.getNodeId(),
                      ConditionClass.PROCESS,
                      500)
                  .highHighLimit(95.0, ushort(900))
                  .highLimit(85.0, ushort(500))
                  .lowLimit(15.0, ushort(500));
            });

    // Rates are percent of span per simulated second, which is what EngineeringUnits being absent
    // means on a rate-of-change alarm. Only the leak exceeds the normal draw rate.
    levelRateAlarm =
        NonExclusiveRateOfChangeAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        LEVEL_RATE_ALARM,
                        "Level Rate of Change",
                        level.getNodeId(),
                        ConditionClass.PROCESS,
                        700)
                    .lowLimit(-1.8, ushort(700)));

    temperatureAlarm =
        NonExclusiveDeviationAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        TEMPERATURE_ALARM,
                        "Temperature Deviation",
                        temperature.getNodeId(),
                        ConditionClass.PROCESS,
                        500)
                    .setpointNode(temperatureSetpoint.getNodeId())
                    .highLimit(5.0)
                    .lowLimit(-5.0)
                    .withShelving(Duration.ofMinutes(30)));

    transmitterAlarm =
        InstrumentDiagnosticAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        TRANSMITTER_ALARM,
                        "Level Transmitter Fault",
                        transmitterHealthy.getNodeId(),
                        ConditionClass.MAINTENANCE,
                        800)
                    .normalState(transmitterNormalState.getNodeId()));

    factory.configureActions(levelAlarm, "Check the makeup valve and restore tank level.");
    factory.configureActions(levelRateAlarm, "Check tank draw and investigate possible leakage.");
    factory.configureActions(temperatureAlarm, "Check tank heating and temperature feedback.");
    factory.configureActions(
        transmitterAlarm, "Repair the level transmitter and verify fresh readings.");
  }

  @Override
  public List<Condition> conditions() {
    return List.of(levelAlarm, levelRateAlarm, temperatureAlarm, transmitterAlarm);
  }

  @Override
  public void publish(PlantSimulation.Sample sample) {
    if (sample.offline()) {
      level.setValue(badValue(COMMUNICATION_ERROR));
      temperature.setValue(badValue(COMMUNICATION_ERROR));
      transmitterHealthy.setValue(badValue(COMMUNICATION_ERROR));
      makeupValve.setValue(badValue(COMMUNICATION_ERROR));
      return;
    }

    factory.setValue(makeupValve, Variant.ofDouble(sample.valve()));
    factory.setValue(temperature, Variant.ofDouble(sample.tankTemperature()));
    factory.setValue(transmitterHealthy, Variant.ofBoolean(!sample.sensorFailed()));
    if (sample.sensorFailed()) {
      level.setValue(badValue(SENSOR_FAILURE));
    } else {
      factory.setValue(level, Variant.ofDouble(sample.level()));
    }
  }

  @Override
  public void evaluate(PlantSimulation.Sample sample) {
    // Part 9 §5.14.2. Loss of remote input changes the local Condition's Quality.
    // Never feed a missing value into a limit or clear an outstanding diagnostic.
    if (sample.offline()) {
      conditions().forEach(condition -> condition.setQuality(NO_COMMUNICATION));
      return;
    }

    // Each call can generate an event. Evaluate a fresh input before restoring Quality so that
    // no event reports the state from before the gap as Good.
    temperatureAlarm.evaluate(sample.tankTemperature() - DEFAULT_TEMPERATURE_SETPOINT);
    temperatureAlarm.setQuality(StatusCode.GOOD);

    transmitterAlarm.evaluate(!sample.sensorFailed(), true);
    transmitterAlarm.setQuality(StatusCode.GOOD);

    if (sample.sensorFailed()) {
      levelAlarm.setQuality(SENSOR_FAILURE);
      levelRateAlarm.setQuality(SENSOR_FAILURE);
      return;
    }

    levelAlarm.evaluate(sample.level());
    levelAlarm.setQuality(StatusCode.GOOD);

    if (sample.ratePending()) {
      levelRateAlarm.setQuality(WAITING_FOR_INITIAL_DATA);
    } else {
      levelRateAlarm.evaluate(sample.levelRate());
      levelRateAlarm.setQuality(StatusCode.GOOD);
    }
  }
}
