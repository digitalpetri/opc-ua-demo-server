package com.digitalpetri.opcua.server.namespace.demo.types;

import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import org.eclipse.milo.opcua.stack.core.types.UaEnumeratedType;
import org.eclipse.milo.opcua.stack.core.types.builtin.ExpandedNodeId;

/** Current stage of the simulated process, independent of whether time is paused. */
public enum SimulationPhase implements UaEnumeratedType {
  Stopped(0),
  Ready(1),
  Running(2),
  Holding(3),
  Offline(4),
  Recovering(5);

  public static final ExpandedNodeId TYPE_ID =
      ExpandedNodeId.of(DemoNamespace.NAMESPACE_URI, "Demo.Types.SimulationPhase");

  private final int value;

  SimulationPhase(int value) {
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
