package com.digitalpetri.opcua.server.namespace.demo.signals;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.OpcUaDemoServer;
import com.digitalpetri.opcua.server.OpcUaTestClient;
import com.digitalpetri.opcua.server.OpcUaTestServerBuilder;
import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.model.variables.AnalogItemTypeNode;
import org.eclipse.milo.opcua.sdk.client.model.variables.TwoStateDiscreteTypeNode;
import org.eclipse.milo.opcua.sdk.client.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.CefactEngineeringUnits;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.ExtensionObject;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UInteger;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UShort;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.eclipse.milo.opcua.stack.core.types.structured.BrowsePath;
import org.eclipse.milo.opcua.stack.core.types.structured.BrowsePathResult;
import org.eclipse.milo.opcua.stack.core.types.structured.BrowsePathTarget;
import org.eclipse.milo.opcua.stack.core.types.structured.Range;
import org.eclipse.milo.opcua.stack.core.types.structured.RelativePath;
import org.eclipse.milo.opcua.stack.core.types.structured.RelativePathElement;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SignalsIT {

  private OpcUaDemoServer server;
  private OpcUaClient client;
  private UShort namespace;

  @BeforeAll
  void setUp(@TempDir Path tempDir) throws Exception {
    // The minimal test configuration leaves the alarm and dynamic fragments disabled.
    server = OpcUaTestServerBuilder.builder().withDataDir(tempDir).build();
    server.startup();
    client = OpcUaTestClient.create(server.getServer());
    client.connect();
    namespace = client.getNamespaceTable().getIndex(DemoNamespace.NAMESPACE_URI);
    assertNotNull(namespace);
  }

  @AfterAll
  void tearDown() throws Exception {
    try {
      if (client != null) client.disconnect();
    } finally {
      if (server != null) server.shutdown();
    }
  }

  @Test
  void anonymousClientCanBrowseAllReadOnlySignalsFromDemo() throws Exception {
    NodeId root = children(new NodeId(namespace, "Demo")).get("Signals");
    assertEquals(new NodeId(namespace, "Demo.Signals"), root);
    Map<String, NodeId> groups = children(root);
    assertEquals(Set.of("Waveforms", "Process", "Diagnostics"), groups.keySet());
    checkGroup(
        groups.get("Waveforms"),
        Set.of("Sine", "Cosine", "Triangle", "Sawtooth", "Square", "Pulse"));
    checkGroup(
        groups.get("Process"),
        Set.of(
            "Setpoint",
            "Temperature",
            "TemperatureNoisy",
            "HeaterOutput",
            "HeaterEnabled",
            "BatchId"));
    checkGroup(
        groups.get("Diagnostics"),
        Set.of("Intermittent", "Uncertain", "Spikes", "Counter", "Slow"));
  }

  private Map<String, NodeId> children(NodeId parent) throws UaException {
    return client.getAddressSpace().browse(parent).stream()
        .collect(
            Collectors.toMap(
                r -> r.getBrowseName().getName(),
                r -> r.getNodeId().toNodeId(client.getNamespaceTable()).orElseThrow()));
  }

  private void checkGroup(NodeId group, Set<String> names) throws UaException {
    Map<String, NodeId> signals = children(group);
    assertEquals(names, signals.keySet());
    for (String name : names) {
      UaVariableNode node = client.getAddressSpace().getVariableNode(signals.get(name));
      NodeId expectedType =
          switch (name) {
            case "Pulse", "HeaterEnabled" -> NodeIds.Boolean;
            case "Counter" -> NodeIds.Int64;
            case "BatchId" -> NodeIds.String;
            default -> NodeIds.Double;
          };
      assertEquals(expectedType, node.getDataType(), name);
      assertEquals(AccessLevel.toValue(AccessLevel.READ_ONLY), node.getAccessLevel(), name);
      assertEquals(100.0, node.getMinimumSamplingInterval(), name);
      assertNotNull(node.getDescription().getText(), name);
    }
  }

  @Test
  void setpointProvidesChartMetadataAndRejectsWrites() throws Exception {
    var node =
        assertInstanceOf(
            AnalogItemTypeNode.class,
            client.getAddressSpace().getVariableNode(id("Process.Setpoint")));
    assertProperties(node, "EngineeringUnits", "EURange");
    assertEquals(CefactEngineeringUnits.CODE_CEL, node.readEngineeringUnits());
    assertEquals(new Range(30.0, 90.0), node.readEuRange());

    UaException error =
        assertThrows(UaException.class, () -> node.writeValue(Variant.ofDouble(60)));
    assertEquals(StatusCodes.Bad_NotWritable, error.getStatusCode().value());
  }

  // Part 8 §5.3.1 defines precision in decimal places for Double, not the step size.
  @Test
  void slowPublishesWholePercentPrecisionAndCalculation() throws UaException {
    var slow =
        assertInstanceOf(
            AnalogItemTypeNode.class,
            client.getAddressSpace().getVariableNode(id("Diagnostics.Slow")));
    assertProperties(slow, "EngineeringUnits", "EURange", "Definition", "ValuePrecision");
    assertEquals(CefactEngineeringUnits.CODE_P1, slow.readEngineeringUnits());
    assertEquals(new Range(0.0, 100.0), slow.readEuRange());
    assertEquals(0.0, slow.readValuePrecision());
    assertTrue(slow.readDefinition().contains("15 percentage points every 10 s"));
  }

  // Part 8 §5.3.3.2 requires both LocalizedText labels on a TwoStateDiscreteType.
  @Test
  void heaterProvidesStateLabelsWhilePlainSignalsHaveNoProperties() throws UaException {
    var heater =
        assertInstanceOf(
            TwoStateDiscreteTypeNode.class,
            client.getAddressSpace().getVariableNode(id("Process.HeaterEnabled")));
    assertProperties(heater, "TrueState", "FalseState");
    assertEquals(LocalizedText.english("Heating"), heater.readTrueState());
    assertEquals(LocalizedText.english("Off"), heater.readFalseState());

    for (String path : List.of("Waveforms.Pulse", "Diagnostics.Counter", "Process.BatchId")) {
      UaVariableNode node = client.getAddressSpace().getVariableNode(id(path));
      assertEquals(NodeIds.BaseDataVariableType, node.getTypeDefinition().getNodeId());
      assertProperties(node);
    }
  }

  private void assertProperties(UaVariableNode node, String... names) throws UaException {
    Set<QualifiedName> properties =
        client.getAddressSpace().browse(node.getNodeId()).stream()
            .filter(r -> NodeIds.HasProperty.equals(r.getReferenceTypeId()))
            .map(r -> r.getBrowseName())
            .collect(Collectors.toSet());
    Set<QualifiedName> expected =
        Arrays.stream(names).map(name -> new QualifiedName(0, name)).collect(Collectors.toSet());
    assertEquals(expected, properties, node.getNodeId().toString());
  }

  // Part 4 §5.9.4 returns one result per path. A missing property in the middle of a batch
  // must leave the other targets readable in request order.
  @Test
  void missingCounterUnitsDoNotDisruptBatchedPropertyLookup() throws Exception {
    NodeId temperature = id("Process.Temperature");
    NodeId heater = id("Process.HeaterEnabled");
    List<BrowsePath> paths =
        List.of(
            propertyPath(temperature, "EngineeringUnits"),
            propertyPath(temperature, "EURange"),
            propertyPath(id("Diagnostics.Counter"), "EngineeringUnits"),
            propertyPath(heater, "TrueState"),
            propertyPath(heater, "FalseState"));

    BrowsePathResult[] results = client.translateBrowsePaths(paths).getResults();
    assertNotNull(results);
    assertEquals(paths.size(), results.length);
    assertEquals(StatusCodes.Bad_NoMatch, results[2].getStatusCode().value());

    List<NodeId> properties =
        List.of(
            targetId(results[0]), targetId(results[1]), targetId(results[3]), targetId(results[4]));
    List<DataValue> values = client.readValues(0.0, TimestampsToReturn.Neither, properties);
    assertEquals(properties.size(), values.size());
    for (DataValue value : values) {
      assertTrue(value.statusCode().isGood(), value::toString);
    }

    var units = assertInstanceOf(ExtensionObject.class, values.get(0).value().value());
    var range = assertInstanceOf(ExtensionObject.class, values.get(1).value().value());
    assertEquals(CefactEngineeringUnits.CODE_CEL, units.decode(client.getStaticEncodingContext()));
    assertEquals(new Range(30.0, 90.0), range.decode(client.getStaticEncodingContext()));
    assertEquals(LocalizedText.english("Heating"), values.get(2).value().value());
    assertEquals(LocalizedText.english("Off"), values.get(3).value().value());
  }

  private static BrowsePath propertyPath(NodeId signal, String name) {
    var element =
        new RelativePathElement(NodeIds.HasProperty, false, true, new QualifiedName(0, name));
    return new BrowsePath(signal, new RelativePath(new RelativePathElement[] {element}));
  }

  private NodeId targetId(BrowsePathResult result) {
    assertTrue(result.getStatusCode().isGood(), result::toString);
    BrowsePathTarget[] targets = result.getTargets();
    assertNotNull(targets);
    assertEquals(1, targets.length);
    assertEquals(UInteger.MAX, targets[0].getRemainingPathIndex());
    return targets[0].getTargetId().toNodeId(client.getNamespaceTable()).orElseThrow();
  }

  // Check actual Publish notifications with a single queued sample, including source time
  // progression when intermediate counter increments are discarded.
  @Test
  void oneSecondPublishingDeliversChangesFromEveryGroup() throws Exception {
    var subscription = new OpcUaSubscription(client, 1000.0);
    subscription.create();
    var sine = new LinkedBlockingQueue<DataValue>();
    var temperature = new LinkedBlockingQueue<DataValue>();
    var batchId = new LinkedBlockingQueue<DataValue>();
    var counter = new LinkedBlockingQueue<DataValue>();
    List<OpcUaMonitoredItem> items =
        List.of(
            monitor("Waveforms.Sine", sine),
            monitor("Process.Temperature", temperature),
            monitor("Process.BatchId", batchId),
            monitor("Diagnostics.Counter", counter));
    subscription.addMonitoredItems(items);
    subscription.synchronizeMonitoredItems();
    for (OpcUaMonitoredItem item : items) {
      assertTrue(item.getCreateResult().orElseThrow().isGood());
      assertEquals(uint(1), item.getRevisedQueueSize().orElseThrow());
      assertEquals(250.0, item.getRevisedSamplingInterval().orElseThrow());
    }

    DataValue first = next(counter);
    DataValue second = next(counter);
    long delta = (long) second.value().value() - (long) first.value().value();
    assertTrue(delta > 0);
    assertEquals(delta * 100, second.sourceTime().getJavaTime() - first.sourceTime().getJavaTime());
    assertNotEquals(next(sine).value(), next(sine).value());
    assertNotEquals(next(temperature).value(), next(temperature).value());

    String label = assertInstanceOf(String.class, next(batchId).value().value());
    assertTrue(label.matches("B-[0-9]{3,}"), label);
  }

  private OpcUaMonitoredItem monitor(String path, BlockingQueue<DataValue> values) {
    OpcUaMonitoredItem item = OpcUaMonitoredItem.newDataItem(id(path));
    item.setSamplingInterval(250.0);
    item.setQueueSize(uint(1));
    item.setDataValueListener((_, value) -> values.add(value));
    return item;
  }

  private NodeId id(String path) {
    return new NodeId(namespace, "Demo.Signals." + path);
  }

  private static DataValue next(BlockingQueue<DataValue> values) throws InterruptedException {
    DataValue value = values.poll(5, TimeUnit.SECONDS);
    assertNotNull(value, "missing data change");
    assertTrue(value.statusCode().isGood());
    assertNotNull(value.sourceTime());
    return value;
  }
}
