package com.digitalpetri.opcua.server.namespace.demo.types;

import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import org.eclipse.milo.opcua.stack.core.types.UaEnumeratedType;
import org.eclipse.milo.opcua.stack.core.types.builtin.ExpandedNodeId;

/** Manual plant incident. None indicates that no incident is selected. */
public enum SimulationScenario implements UaEnumeratedType {
  None(0),
  Vibration(1),
  TankFill(2),
  FeedLoss(3),
  SensorFault(4),
  CoolingLoss(5),
  PumpStall(6),
  LoadRejection(7),
  FlameLoss(8),
  TankLeak(9),
  HeaterFault(10),
  CpuFault(11);

  public static final ExpandedNodeId TYPE_ID =
      ExpandedNodeId.of(DemoNamespace.NAMESPACE_URI, "Demo.Types.SimulationScenario");

  private final int value;

  SimulationScenario(int value) {
    this.value = value;
  }

  @Override
  public int getValue() {
    return value;
  }

  @Override
  public ExpandedNodeId getTypeId() {
    return TYPE_ID;
  }
}
