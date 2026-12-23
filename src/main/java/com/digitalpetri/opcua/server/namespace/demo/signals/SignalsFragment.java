package com.digitalpetri.opcua.server.namespace.demo.signals;

import static com.digitalpetri.opcua.server.namespace.demo.Util.deriveChildNodeId;
import static org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits.CODE_C62;
import static org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits.CODE_CEL;
import static org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits.CODE_P1;

import com.digitalpetri.opcua.server.namespace.demo.DemoAddressSpaceFragment;
import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import java.time.Instant;
import java.util.function.Function;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.Reference;
import org.eclipse.milo.opcua.sdk.core.Reference.Direction;
import org.eclipse.milo.opcua.sdk.core.ValueRanks;
import org.eclipse.milo.opcua.sdk.server.AddressSpaceFilter;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.SimpleAddressSpaceFilter;
import org.eclipse.milo.opcua.sdk.server.model.variables.AnalogItemTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.variables.BaseDataVariableTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.variables.TwoStateDiscreteTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaFolderNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilters;
import org.eclipse.milo.opcua.sdk.server.nodes.instantiation.BrowsePath;
import org.eclipse.milo.opcua.sdk.server.nodes.instantiation.InstantiationRequest;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UByte;
import org.eclipse.milo.opcua.stack.core.types.structured.EUInformation;
import org.eclipse.milo.opcua.stack.core.types.structured.Range;

/** Read-only trend and data-logging examples under {@code Demo/Signals}. */
public final class SignalsFragment extends DemoAddressSpaceFragment {

  private static final Range AMPLITUDE = new Range(-100.0, 100.0);
  private static final Range TEMPERATURE = new Range(30.0, 90.0);
  private static final Range PERCENT = new Range(0.0, 100.0);
  private static final UByte READ_ONLY = AccessLevel.toValue(AccessLevel.READ_ONLY);

  private final AddressSpaceFilter filter =
      SimpleAddressSpaceFilter.create(getNodeManager()::containsNode);
  private final SignalClock clock = new SignalClock(Instant.now(), System::nanoTime);

  /** Attach the signals to the lifecycle of the demo namespace. */
  public SignalsFragment(OpcUaServer server, DemoNamespace namespace) {
    super(server, namespace);

    getLifecycleManager()
        .addStartupTask(() -> {
          NodeId root = folder(namespace.getDemoFolder().getNodeId(), "Signals");
          try {
            addWaveforms(folder(root, "Waveforms"));
            addProcess(folder(root, "Process"));
            addDiagnostics(folder(root, "Diagnostics"));
          } catch (UaException e) {
            throw new IllegalStateException("failed to create Demo/Signals", e);
          }
        });
  }

  @Override
  public AddressSpaceFilter getFilter() {
    return filter;
  }

  private void addWaveforms(NodeId parent) throws UaException {
    analog(parent, "Sine", "20 s sine wave, rising from zero.", CODE_C62, AMPLITUDE, s -> s.sine);
    analog(parent, "Cosine", "Leads Sine by 5 s.", CODE_C62, AMPLITUDE, s -> s.cosine);
    analog(
        parent,
        "Triangle",
        "Linear ramps between the extrema of Sine.",
        CODE_C62,
        AMPLITUDE,
        s -> s.triangle);
    analog(
        parent,
        "Sawtooth",
        "Rising ramp that resets every 20 s.",
        CODE_C62,
        AMPLITUDE,
        s -> s.sawtooth);
    analog(
        parent,
        "Square",
        "High during the positive half of Sine.",
        CODE_C62,
        AMPLITUDE,
        s -> s.square);
    scalar(parent, "Pulse", "On for 2 s every 10 s.", NodeIds.Boolean, s -> s.pulse);
  }

  private void addProcess(NodeId parent) throws UaException {
    analog(
        parent,
        "Setpoint",
        "Alternates between 45 and 75 °C every 12 s.",
        CODE_CEL,
        TEMPERATURE,
        s -> s.setpoint);
    analog(
        parent,
        "Temperature",
        "Temperature response with lag and overshoot.",
        CODE_CEL,
        TEMPERATURE,
        s -> s.temperature);
    analog(
        parent,
        "TemperatureNoisy",
        "Temperature with up to ±1.5 °C of sensor noise.",
        CODE_CEL,
        TEMPERATURE,
        s -> s.temperatureNoisy);
    analog(
        parent,
        "HeaterOutput",
        "Heater power requested by the temperature controller.",
        CODE_P1,
        PERCENT,
        s -> s.heaterOutput);

    TwoStateDiscreteTypeNode heater =
        variable(
            InstantiationRequest.of(TwoStateDiscreteTypeNode.class, NodeIds.TwoStateDiscreteType),
            parent,
            "HeaterEnabled",
            "True while the controller requests heat.",
            NodeIds.Boolean,
            s -> s.heaterEnabled);
    heater.setTrueState(LocalizedText.english("Heating"));
    heater.setFalseState(LocalizedText.english("Off"));

    scalar(
        parent,
        "BatchId",
        "Starts at B-001 and advances every 24 s when the setpoint rises to 75 °C.",
        NodeIds.String,
        s -> s.batchId);
  }

  private void addDiagnostics(NodeId parent) throws UaException {
    analog(
        parent,
        "Intermittent",
        "Sine with a 3 s communication loss every 12 s.",
        CODE_C62,
        AMPLITUDE,
        s -> s.intermittent);
    analog(
        parent,
        "Uncertain",
        "Cosine with 3 s of uncertain sensor accuracy every 12 s.",
        CODE_C62,
        AMPLITUDE,
        s -> s.uncertain);
    analog(
        parent, "Spikes", "Alternating 1.5 s and 200 ms peaks.", CODE_P1, PERCENT, s -> s.spikes);
    scalar(
        parent,
        "Counter",
        "Increments every 100 ms from 10 billion at startup.",
        NodeIds.Int64,
        s -> s.counter);

    AnalogItemTypeNode slow =
        analog(
            parent,
            "Slow",
            "Staircase with 10 s holds.",
            CODE_P1,
            PERCENT,
            s -> s.slow,
            "ValuePrecision",
            "Definition");
    slow.setValuePrecision(0.0);
    slow.setDefinition(
        "Start at 20%, add 15 percentage points every 10 s, then reset to 20% after 80%.");
  }

  private NodeId folder(NodeId parent, String name) {
    NodeId id = deriveChildNodeId(parent, name);
    var folder =
        new UaFolderNode(
            getNodeContext(),
            id,
            new QualifiedName(id.getNamespaceIndex(), name),
            LocalizedText.english(name));
    getNodeManager().addNode(folder);
    folder.addReference(new Reference(id, NodeIds.Organizes, parent.expanded(), Direction.INVERSE));
    return id;
  }

  private AnalogItemTypeNode analog(
      NodeId parent,
      String name,
      String description,
      EUInformation units,
      Range range,
      Function<SignalSample, DataValue> value,
      String... optionalProperties)
      throws UaException {
    InstantiationRequest.Builder<AnalogItemTypeNode> request =
        InstantiationRequest.of(AnalogItemTypeNode.class, NodeIds.AnalogItemType)
            .includeOptional(BrowsePath.of(new QualifiedName(0, "EngineeringUnits")));
    for (String property : optionalProperties) {
      request.includeOptional(BrowsePath.of(new QualifiedName(0, property)));
    }

    AnalogItemTypeNode node = variable(request, parent, name, description, NodeIds.Double, value);
    node.setEngineeringUnits(units);
    node.setEuRange(range);
    return node;
  }

  private void scalar(
      NodeId parent,
      String name,
      String description,
      NodeId dataType,
      Function<SignalSample, DataValue> value)
      throws UaException {
    InstantiationRequest.Builder<BaseDataVariableTypeNode> request =
        InstantiationRequest.of(BaseDataVariableTypeNode.class, NodeIds.BaseDataVariableType);
    variable(request, parent, name, description, dataType, value);
  }

  private <T extends UaVariableNode> T variable(
      InstantiationRequest.Builder<T> builder,
      NodeId parent,
      String name,
      String description,
      NodeId dataType,
      Function<SignalSample, DataValue> value)
      throws UaException {
    InstantiationRequest<T> request =
        builder
            .nodeId(deriveChildNodeId(parent, name))
            .browseName(new QualifiedName(parent.getNamespaceIndex(), name))
            .displayName(LocalizedText.english(name))
            .description(LocalizedText.english(description))
            .parent(parent, NodeIds.Organizes)
            .target(getNodeManager())
            .rootAttribute(AttributeId.DataType, dataType)
            .rootAttribute(AttributeId.ValueRank, ValueRanks.Scalar)
            .rootAttribute(AttributeId.AccessLevel, READ_ONLY)
            .rootAttribute(AttributeId.UserAccessLevel, READ_ONLY)
            .rootAttribute(
                AttributeId.MinimumSamplingInterval, (double) SignalSample.INTERVAL_MILLIS)
            .value(value.apply(clock.current()))
            .build();

    T node = getServer().getNodeInstantiator().instantiate(request).root();
    node.getFilterChain().addLast(AttributeFilters.getValue(_ -> value.apply(clock.current())));
    return node;
  }
}
