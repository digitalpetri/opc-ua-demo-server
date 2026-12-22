package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.ushort;

import java.util.List;
import org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveDeviationAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.OffNormalAlarm;
import org.eclipse.milo.opcua.sdk.server.model.variables.AnalogItemTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.structured.Range;

/** B-100 reports steam conditions, drum inventory, feed availability and pilot flame. */
final class BoilerModel implements EquipmentModel {

  static final String NAME = "B-100";

  static final String DRUM_LEVEL = "DrumLevel";
  static final String STEAM_PRESSURE = "SteamPressure";
  static final String OUTLET_TEMPERATURE = "OutletTemperature";
  static final String TEMPERATURE_SETPOINT = "TemperatureSetpoint";
  static final String PILOT_FLAME = "PilotFlame";
  static final String PILOT_FLAME_NORMAL_STATE = "PilotFlameNormalState";

  static final String DRUM_LEVEL_ALARM = "DrumLevelAlarm";
  static final String STEAM_PRESSURE_ALARM = "SteamPressureAlarm";
  static final String OUTLET_TEMPERATURE_ALARM = "OutletTemperatureAlarm";
  static final String PILOT_FLAME_ALARM = "PilotFlameAlarm";

  private static final double DEFAULT_TEMPERATURE_SETPOINT = 300.0;

  private final AnalogItemTypeNode drumLevel;
  private final AnalogItemTypeNode steamPressure;
  private final AnalogItemTypeNode outletTemperature;
  private final UaVariableNode pilotFlame;
  private final UaVariableNode feedAvailable;

  private final NonExclusiveLevelAlarm drumLevelAlarm;
  private final ExclusiveLevelAlarm steamPressureAlarm;
  private final ExclusiveDeviationAlarm outletTemperatureAlarm;
  private final OffNormalAlarm pilotFlameAlarm;

  private final AlarmNodeFactory factory;

  BoilerModel(AlarmNodeFactory factory, UaObjectNode areaNode) throws UaException {
    this.factory = factory;

    UaObjectNode node = factory.equipmentNode(areaNode, NAME);
    NodeId id = node.getNodeId();

    feedAvailable = factory.booleanVariable(id, "FeedAvailable", true);

    drumLevel =
        factory.analogVariable(
            id, DRUM_LEVEL, CefactEngineeringUnits.CODE_P1, new Range(0.0, 100.0), 50.0);
    steamPressure =
        factory.analogVariable(
            id, STEAM_PRESSURE, CefactEngineeringUnits.CODE_BAR, new Range(0.0, 50.0), 36.0);
    outletTemperature =
        factory.analogVariable(
            id,
            OUTLET_TEMPERATURE,
            CefactEngineeringUnits.CODE_CEL,
            new Range(0.0, 400.0),
            DEFAULT_TEMPERATURE_SETPOINT);
    AnalogItemTypeNode temperatureSetpoint =
        factory.analogVariable(
            id,
            TEMPERATURE_SETPOINT,
            CefactEngineeringUnits.CODE_CEL,
            new Range(0.0, 400.0),
            DEFAULT_TEMPERATURE_SETPOINT);
    pilotFlame = factory.booleanVariable(id, PILOT_FLAME, true);
    UaVariableNode pilotFlameNormalState =
        factory.booleanVariable(id, PILOT_FLAME_NORMAL_STATE, true);

    drumLevelAlarm =
        NonExclusiveLevelAlarm.create(
            factory.nodeContext(),
            builder -> {
              builder.lowDeadband(2.0);

              factory
                  .condition(
                      builder,
                      node,
                      DRUM_LEVEL_ALARM,
                      "Drum Level",
                      drumLevel.getNodeId(),
                      ConditionClass.PROCESS,
                      500)
                  .highHighLimit(90.0, ushort(700))
                  .highLimit(80.0, ushort(500))
                  .lowLimit(20.0, ushort(500))
                  .lowLowLimit(10.0, ushort(900))
                  .withConfirm();
            });

    steamPressureAlarm =
        ExclusiveLevelAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        STEAM_PRESSURE_ALARM,
                        "Steam Pressure",
                        steamPressure.getNodeId(),
                        ConditionClass.PROCESS,
                        500)
                    .highLimit(42.0, ushort(500))
                    .highHighLimit(45.0, ushort(800))
                    .highDeadband(0.5)
                    .highHighDeadband(0.5));

    outletTemperatureAlarm =
        ExclusiveDeviationAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        OUTLET_TEMPERATURE_ALARM,
                        "Outlet Temperature Deviation",
                        outletTemperature.getNodeId(),
                        ConditionClass.PROCESS,
                        500)
                    .setpointNode(temperatureSetpoint.getNodeId())
                    .highLimit(15.0)
                    .lowLimit(-15.0));

    pilotFlameAlarm =
        OffNormalAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        PILOT_FLAME_ALARM,
                        "Pilot Flame",
                        pilotFlame.getNodeId(),
                        ConditionClass.PROCESS,
                        800)
                    .normalState(pilotFlameNormalState.getNodeId()));

    factory.configureActions(drumLevelAlarm, "Check feed availability and restore drum inventory.");
    factory.configureActions(steamPressureAlarm, "Check firing rate and steam demand.");
    factory.configureActions(
        outletTemperatureAlarm, "Check firing and outlet temperature control.");
    factory.configureActions(
        pilotFlameAlarm, "Check pilot flame feedback and the burner interlock.");
  }

  @Override
  public List<Condition> conditions() {
    return List.of(drumLevelAlarm, steamPressureAlarm, outletTemperatureAlarm, pilotFlameAlarm);
  }

  @Override
  public void publish(PlantSimulation.Sample sample) {
    factory.setValue(feedAvailable, Variant.ofBoolean(sample.running()));
    factory.setValue(pilotFlame, Variant.ofBoolean(sample.flame()));
    factory.setValue(drumLevel, Variant.ofDouble(sample.drum()));
    factory.setValue(steamPressure, Variant.ofDouble(sample.pressure()));
    factory.setValue(outletTemperature, Variant.ofDouble(sample.outletTemperature()));
  }

  @Override
  public void evaluate(PlantSimulation.Sample sample) {
    drumLevelAlarm.evaluate(sample.drum());
    steamPressureAlarm.evaluate(sample.pressure());
    outletTemperatureAlarm.evaluate(sample.outletTemperature() - DEFAULT_TEMPERATURE_SETPOINT);
    pilotFlameAlarm.evaluate(sample.flame(), true);
  }
}
