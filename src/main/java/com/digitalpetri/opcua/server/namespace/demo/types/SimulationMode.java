package com.digitalpetri.opcua.server.namespace.demo.types;

import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import org.eclipse.milo.opcua.stack.core.types.UaEnumeratedType;
import org.eclipse.milo.opcua.stack.core.types.builtin.ExpandedNodeId;

/** Operating mode of the shared alarm simulation. */
public enum SimulationMode implements UaEnumeratedType {
  Off(0),
  Manual(1),
  Automatic(2);

  public static final ExpandedNodeId TYPE_ID =
      ExpandedNodeId.of(DemoNamespace.NAMESPACE_URI, "Demo.Types.SimulationMode");

  private final int value;

  SimulationMode(int value) {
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
