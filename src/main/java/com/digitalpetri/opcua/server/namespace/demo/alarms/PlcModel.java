package com.digitalpetri.opcua.server.namespace.demo.alarms;

import java.util.List;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.conditions.SystemDiagnosticAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.SystemOffNormalAlarm;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;

/** PLC-01 reports CPU diagnostics independently of the tank I/O link. */
final class PlcModel implements EquipmentModel {

  static final String NAME = "PLC-01";

  static final String COMMS_HEALTHY = "CommunicationHealthy";
  static final String CPU_HEALTHY = "CpuHealthy";
  static final String HEALTHY_NORMAL_STATE = "HealthyNormalState";

  static final String COMMS_ALARM = "CommunicationAlarm";
  static final String CPU_ALARM = "CpuDiagnosticAlarm";

  private final UaVariableNode commsHealthy;
  private final UaVariableNode cpuHealthy;

  private final SystemOffNormalAlarm commsAlarm;
  private final SystemDiagnosticAlarm cpuAlarm;

  private final AlarmNodeFactory factory;

  PlcModel(AlarmNodeFactory factory, UaObjectNode areaNode) throws UaException {
    this.factory = factory;
    UaObjectNode node = factory.equipmentNode(areaNode, NAME);
    NodeId id = node.getNodeId();

    commsHealthy = factory.booleanVariable(id, COMMS_HEALTHY, true);
    cpuHealthy = factory.booleanVariable(id, CPU_HEALTHY, true);
    UaVariableNode healthyNormalState = factory.booleanVariable(id, HEALTHY_NORMAL_STATE, true);

    commsAlarm =
        SystemOffNormalAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        COMMS_ALARM,
                        "Remote I/O Communication Lost",
                        commsHealthy.getNodeId(),
                        ConditionClass.SYSTEM,
                        900)
                    .normalState(healthyNormalState.getNodeId()));

    cpuAlarm =
        SystemDiagnosticAlarm.create(
            factory.nodeContext(),
            builder ->
                factory
                    .condition(
                        builder,
                        node,
                        CPU_ALARM,
                        "CPU Fault",
                        cpuHealthy.getNodeId(),
                        ConditionClass.SYSTEM,
                        800)
                    .normalState(healthyNormalState.getNodeId()));

    factory.configureActions(
        commsAlarm, "Restore PLC-01 communication and verify tank measurements.");
    factory.configureActions(cpuAlarm, "Check PLC-01 diagnostics.");
  }

  @Override
  public List<Condition> conditions() {
    return List.of(commsAlarm, cpuAlarm);
  }

  @Override
  public void publish(PlantSimulation.Sample sample) {
    factory.setValue(cpuHealthy, Variant.ofBoolean(sample.cpuHealthy()));
    factory.setValue(commsHealthy, Variant.ofBoolean(!sample.offline()));
  }

  @Override
  public void evaluate(PlantSimulation.Sample sample) {
    commsAlarm.evaluate(!sample.offline(), true);
    cpuAlarm.evaluate(sample.cpuHealthy(), true);
  }
}
