package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.OpcUaDemoServer;
import com.digitalpetri.opcua.server.OpcUaTestClient;
import com.digitalpetri.opcua.server.OpcUaTestServerBuilder;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.sdk.core.Reference;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.conditions.AlarmCondition;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.conditions.DiscreteAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveDeviationAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.ExclusiveRateOfChangeAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.InstrumentDiagnosticAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveDeviationAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveLevelAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.NonExclusiveRateOfChangeAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.OffNormalAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.SystemDiagnosticAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.SystemOffNormalAlarm;
import org.eclipse.milo.opcua.sdk.server.conditions.TripAlarm;
import org.eclipse.milo.opcua.sdk.server.model.objects.ConditionTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.DiscreteAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.ExclusiveDeviationAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.ExclusiveLevelAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.ExclusiveRateOfChangeAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.InstrumentDiagnosticAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.NonExclusiveDeviationAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.NonExclusiveLevelAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.NonExclusiveRateOfChangeAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.OffNormalAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.SystemDiagnosticAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.SystemOffNormalAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.model.objects.TripAlarmTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.BrowseDirection;
import org.eclipse.milo.opcua.stack.core.types.enumerated.BrowseResultMask;
import org.eclipse.milo.opcua.stack.core.types.structured.BrowseDescription;
import org.eclipse.milo.opcua.stack.core.types.structured.BrowseResult;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodRequest;
import org.eclipse.milo.opcua.stack.core.types.structured.ContentFilter;
import org.eclipse.milo.opcua.stack.core.types.structured.ContentFilterElement;
import org.eclipse.milo.opcua.stack.core.types.structured.EventFilter;
import org.eclipse.milo.opcua.stack.core.types.structured.ReferenceDescription;
import org.eclipse.milo.opcua.stack.core.types.structured.SimpleAttributeOperand;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercise the plant hierarchy, notifier scope and alarm inventory from an OPC UA client. */
class AlarmNodesIT {

  private static final int NAMESPACE_INDEX = 2;
  private static final Duration TIMEOUT = Duration.ofSeconds(15);

  private static final String SIM = "Demo.Alarms.Simulation";
  private static final String BOILER = AlarmNodesFragment.POWER_HOUSE_ID + ".B-100";
  private static final String PUMP = AlarmNodesFragment.POWER_HOUSE_ID + ".P-101";
  private static final String TANK = AlarmNodesFragment.TANK_FARM_ID + ".TK-200";
  private static final String PLC = AlarmNodesFragment.TANK_FARM_ID + ".PLC-01";

  private static final List<AlarmSpec> POWER_HOUSE_ALARMS =
      List.of(
          new AlarmSpec(
              BOILER,
              "DrumLevelAlarm",
              NonExclusiveLevelAlarm.class,
              NonExclusiveLevelAlarmTypeNode.class,
              NodeIds.NonExclusiveLevelAlarmType),
          new AlarmSpec(
              BOILER,
              "SteamPressureAlarm",
              ExclusiveLevelAlarm.class,
              ExclusiveLevelAlarmTypeNode.class,
              NodeIds.ExclusiveLevelAlarmType),
          new AlarmSpec(
              BOILER,
              "OutletTemperatureAlarm",
              ExclusiveDeviationAlarm.class,
              ExclusiveDeviationAlarmTypeNode.class,
              NodeIds.ExclusiveDeviationAlarmType),
          new AlarmSpec(
              BOILER,
              "PilotFlameAlarm",
              OffNormalAlarm.class,
              OffNormalAlarmTypeNode.class,
              NodeIds.OffNormalAlarmType),
          new AlarmSpec(
              PUMP,
              "BearingTemperatureAlarm",
              ExclusiveLevelAlarm.class,
              ExclusiveLevelAlarmTypeNode.class,
              NodeIds.ExclusiveLevelAlarmType),
          new AlarmSpec(
              PUMP,
              "VibrationAlarm",
              NonExclusiveLevelAlarm.class,
              NonExclusiveLevelAlarmTypeNode.class,
              NodeIds.NonExclusiveLevelAlarmType),
          new AlarmSpec(
              PUMP,
              "WindingTemperatureAlarm",
              ExclusiveRateOfChangeAlarm.class,
              ExclusiveRateOfChangeAlarmTypeNode.class,
              NodeIds.ExclusiveRateOfChangeAlarmType),
          new AlarmSpec(
              PUMP,
              "OverloadTripAlarm",
              TripAlarm.class,
              TripAlarmTypeNode.class,
              NodeIds.TripAlarmType),
          new AlarmSpec(
              PUMP,
              "CommandedStateAlarm",
              DiscreteAlarm.class,
              DiscreteAlarmTypeNode.class,
              NodeIds.DiscreteAlarmType));

  private static final List<AlarmSpec> TANK_FARM_ALARMS =
      List.of(
          new AlarmSpec(
              TANK,
              "LevelAlarm",
              NonExclusiveLevelAlarm.class,
              NonExclusiveLevelAlarmTypeNode.class,
              NodeIds.NonExclusiveLevelAlarmType),
          new AlarmSpec(
              TANK,
              "LevelRateAlarm",
              NonExclusiveRateOfChangeAlarm.class,
              NonExclusiveRateOfChangeAlarmTypeNode.class,
              NodeIds.NonExclusiveRateOfChangeAlarmType),
          new AlarmSpec(
              TANK,
              "TemperatureAlarm",
              NonExclusiveDeviationAlarm.class,
              NonExclusiveDeviationAlarmTypeNode.class,
              NodeIds.NonExclusiveDeviationAlarmType),
          new AlarmSpec(
              TANK,
              "LevelTransmitterAlarm",
              InstrumentDiagnosticAlarm.class,
              InstrumentDiagnosticAlarmTypeNode.class,
              NodeIds.InstrumentDiagnosticAlarmType),
          new AlarmSpec(
              PLC,
              "CommunicationAlarm",
              SystemOffNormalAlarm.class,
              SystemOffNormalAlarmTypeNode.class,
              NodeIds.SystemOffNormalAlarmType),
          new AlarmSpec(
              PLC,
              "CpuDiagnosticAlarm",
              SystemDiagnosticAlarm.class,
              SystemDiagnosticAlarmTypeNode.class,
              NodeIds.SystemDiagnosticAlarmType));

  private static final List<AlarmSpec> ALL_ALARMS =
      Stream.concat(POWER_HOUSE_ALARMS.stream(), TANK_FARM_ALARMS.stream()).toList();

  @Test
  void buildsNotifierHierarchyWithoutServerShortcutWiring(@TempDir Path tempDir) throws Exception {
    withServer(
        tempDir,
        server -> {
          NodeId plantId = nodeId(AlarmNodesFragment.PLANT_ID);
          NodeId powerHouseId = nodeId(AlarmNodesFragment.POWER_HOUSE_ID);
          NodeId tankFarmId = nodeId(AlarmNodesFragment.TANK_FARM_ID);

          // Structure: the plant, both areas, and every equipment node exist and are subscribable.
          assertNotNull(managedNode(server, nodeId(AlarmNodesFragment.ROOT_ID)));
          List<NodeId> notifierIds =
              List.of(
                  plantId,
                  powerHouseId,
                  tankFarmId,
                  nodeId(BOILER),
                  nodeId(PUMP),
                  nodeId(TANK),
                  nodeId(PLC));

          for (NodeId notifierId : notifierIds) {
            UaNode notifier = managedNode(server, notifierId);
            assertTrue(
                notifier instanceof UaObjectNode, () -> notifierId + " is not a UaObjectNode");

            assertEquals(
                0x01,
                ((UaObjectNode) notifier).getEventNotifier().intValue() & 0x01,
                () -> "SubscribeToEvents not set on " + notifierId);
          }

          // HasNotifier pairs exist in both directions throughout the hierarchy.
          assertReferencePair(server, NodeIds.Server, NodeIds.HasNotifier, plantId);
          assertReferencePair(server, plantId, NodeIds.HasNotifier, powerHouseId);
          assertReferencePair(server, plantId, NodeIds.HasNotifier, tankFarmId);
          assertReferencePair(server, powerHouseId, NodeIds.HasNotifier, nodeId(BOILER));
          assertReferencePair(server, powerHouseId, NodeIds.HasNotifier, nodeId(PUMP));
          assertReferencePair(server, tankFarmId, NodeIds.HasNotifier, nodeId(TANK));
          assertReferencePair(server, tankFarmId, NodeIds.HasNotifier, nodeId(PLC));

          // The regression guard: condition wiring must not have added a Server -> HasEventSource
          // shortcut to any equipment node, which would leak every event past the area scope.
          Set<NodeId> equipmentIds =
              Set.of(nodeId(BOILER), nodeId(PUMP), nodeId(TANK), nodeId(PLC));

          List<NodeId> shortcuts =
              server.getAddressSpaceManager().getManagedReferences(NodeIds.Server).stream()
                  .filter(Reference::isForward)
                  .filter(r -> NodeIds.HasEventSource.equals(r.getReferenceTypeId()))
                  .flatMap(r -> localNodeId(server, r).stream())
                  .filter(equipmentIds::contains)
                  .toList();

          assertTrue(
              shortcuts.isEmpty(),
              () -> "Server has direct HasEventSource shortcuts to equipment: " + shortcuts);
        });
  }

  @Test
  void registersEveryAlarmWithTheExpectedBehaviorAndType(@TempDir Path tempDir) throws Exception {
    withServer(
        tempDir,
        server -> {
          for (AlarmSpec spec : ALL_ALARMS) {
            NodeId conditionId = spec.conditionId();
            Condition condition = condition(server, conditionId);

            assertEquals(spec.conditionClass(), condition.getClass(), spec.conditionName());
            assertEquals(spec.nodeClass(), condition.getNode().getClass(), spec.conditionName());
            assertEquals(
                spec.eventType(), condition.getNode().getEventType(), spec.conditionName());
            assertSame(condition.getNode(), managedNode(server, conditionId));

            // The condition source is the equipment node, which is what puts its events in the
            // area's scope.
            assertEquals(
                nodeId(spec.equipmentId()),
                condition.getNode().getSourceNode(),
                spec.conditionName());
          }
        });
  }

  @Test
  void exposesThePlantToABrowsingClient(@TempDir Path tempDir) throws Exception {
    withServer(
        tempDir,
        (server, client) -> {
          // Walk the path a user takes in a client, which is the one way of reaching the plant that
          // resolving NodeIds directly never exercises.
          NodeId demoFolder = nodeId("Demo");

          assertBrowsableChild(client, demoFolder, "Alarms", nodeId(AlarmNodesFragment.ROOT_ID));
          assertBrowsableChild(
              client, nodeId(AlarmNodesFragment.ROOT_ID), "Simulation", nodeId(SIM));
          for (String method :
              List.of(
                  "SetMode",
                  "SetPaused",
                  "Step",
                  "Start",
                  "Recover",
                  "ResetTrip",
                  "SetCommsLoss")) {
            assertBrowsableChild(client, nodeId(SIM), method, nodeId(SIM + "." + method));
          }
          assertBrowsableChild(
              client,
              nodeId(AlarmNodesFragment.ROOT_ID),
              "Plant",
              nodeId(AlarmNodesFragment.PLANT_ID));
          assertBrowsableChild(
              client,
              nodeId(AlarmNodesFragment.PLANT_ID),
              "PowerHouse",
              nodeId(AlarmNodesFragment.POWER_HOUSE_ID));
          assertBrowsableChild(
              client,
              nodeId(AlarmNodesFragment.PLANT_ID),
              "TankFarm",
              nodeId(AlarmNodesFragment.TANK_FARM_ID));
          assertBrowsableChild(
              client, nodeId(AlarmNodesFragment.POWER_HOUSE_ID), "B-100", nodeId(BOILER));
          assertBrowsableChild(
              client, nodeId(AlarmNodesFragment.POWER_HOUSE_ID), "P-101", nodeId(PUMP));
          assertBrowsableChild(
              client, nodeId(AlarmNodesFragment.TANK_FARM_ID), "TK-200", nodeId(TANK));
          assertBrowsableChild(
              client, nodeId(AlarmNodesFragment.TANK_FARM_ID), "PLC-01", nodeId(PLC));

          // A process variable and its alarm are both reachable from the equipment: the variable
          // hierarchically, the condition over HasCondition.
          assertBrowsableChild(client, nodeId(BOILER), "DrumLevel", nodeId(BOILER + ".DrumLevel"));

          BrowseResult conditions =
              client.browse(
                  new BrowseDescription(
                      nodeId(BOILER),
                      BrowseDirection.Forward,
                      NodeIds.HasCondition,
                      true,
                      uint(0),
                      uint(BrowseResultMask.All.getValue())));

          assertTrue(conditions.getStatusCode().isGood());
          assertTrue(
              references(conditions).stream()
                  .anyMatch(r ->
                      r.getNodeId()
                          .toNodeId(server.getNamespaceTable())
                          .filter(nodeId(BOILER + ".DrumLevelAlarm")::equals)
                          .isPresent()),
              "the boiler exposes no HasCondition reference to its drum level alarm");
        });
  }

  @Test
  void scopesEventsToTheSubscribedAreaAndEquipment(@TempDir Path tempDir) throws Exception {
    withServer(
        tempDir,
        (server, client) -> {
          Set<NodeId> boilerSources = Set.of(nodeId(BOILER));
          Set<NodeId> powerHouseSources = Set.of(nodeId(BOILER), nodeId(PUMP));
          Set<NodeId> tankFarmSources = Set.of(nodeId(TANK), nodeId(PLC));

          OpcUaSubscription subscription = new OpcUaSubscription(client, 10.0);
          subscription.create();

          try {
            var boilerEvents = new CopyOnWriteArrayList<NodeId>();
            var powerHouseEvents = new CopyOnWriteArrayList<NodeId>();
            var tankFarmEvents = new CopyOnWriteArrayList<NodeId>();
            var serverEvents = new CopyOnWriteArrayList<NodeId>();

            OpcUaMonitoredItem boilerItem = eventItem(nodeId(BOILER), boilerEvents::add);
            OpcUaMonitoredItem powerHouseItem =
                eventItem(nodeId(AlarmNodesFragment.POWER_HOUSE_ID), powerHouseEvents::add);
            OpcUaMonitoredItem tankFarmItem =
                eventItem(nodeId(AlarmNodesFragment.TANK_FARM_ID), tankFarmEvents::add);
            OpcUaMonitoredItem serverItem = eventItem(NodeIds.Server, serverEvents::add);

            subscription.addMonitoredItems(
                List.of(boilerItem, powerHouseItem, tankFarmItem, serverItem));
            subscription.synchronizeMonitoredItems();

            assertTrue(boilerItem.getCreateResult().orElseThrow().isGood());
            assertTrue(powerHouseItem.getCreateResult().orElseThrow().isGood());
            assertTrue(tankFarmItem.getCreateResult().orElseThrow().isGood());
            assertTrue(serverItem.getCreateResult().orElseThrow().isGood());

            simulation(client, "SetMode", Variant.ofEnum(SimulationMode.Manual));
            simulation(client, "SetPaused", Variant.ofBoolean(true));
            simulation(client, "Start", Variant.ofEnum(SimulationScenario.FeedLoss));
            simulation(client, "Step", Variant.ofUInt32(uint(32)));
            simulation(client, "ResetTrip");
            simulation(client, "Recover");
            simulation(client, "Step", Variant.ofUInt32(uint(42)));
            simulation(client, "Start", Variant.ofEnum(SimulationScenario.SensorFault));
            simulation(client, "SetCommsLoss", Variant.ofBoolean(true));

            awaitTrue(
                () ->
                    boilerEvents.containsAll(boilerSources)
                        && powerHouseEvents.containsAll(powerHouseSources)
                        && tankFarmEvents.containsAll(tankFarmSources),
                "did not receive alarm events from all four machines");

            assertTrue(
                boilerEvents.stream().allMatch(boilerSources::contains),
                () -> "B-100 item received out-of-scope events: " + boilerEvents);
            assertTrue(
                powerHouseEvents.stream().allMatch(powerHouseSources::contains),
                () -> "PowerHouse item received out-of-scope events: " + powerHouseEvents);
            assertTrue(
                tankFarmEvents.stream().allMatch(tankFarmSources::contains),
                () -> "TankFarm item received out-of-scope events: " + tankFarmEvents);

            // The Server node sits above both areas, so it sees everything they see.
            awaitTrue(
                () ->
                    serverEvents.stream().anyMatch(powerHouseSources::contains)
                        && serverEvents.stream().anyMatch(tankFarmSources::contains),
                "Server-scoped item did not receive events from both areas");
          } finally {
            subscription.delete();
          }
        });
  }

  // Each advertised fault must be playable on the same plant, including rates that have
  // already returned to normal by the time the operator inspects the retained list.
  @Test
  void manualScenariosReachAllFifteenConditions(@TempDir Path tempDir) throws Exception {
    withServer(
        tempDir,
        (server, client) -> {
          simulation(client, "SetMode", Variant.ofEnum(SimulationMode.Manual));
          simulation(client, "SetPaused", Variant.ofBoolean(true));
          Map<SimulationScenario, Set<String>> expected =
              Map.ofEntries(
                  Map.entry(SimulationScenario.Vibration, Set.of("VibrationAlarm")),
                  Map.entry(SimulationScenario.TankFill, Set.of("LevelAlarm")),
                  Map.entry(
                      SimulationScenario.FeedLoss, Set.of("OverloadTripAlarm", "DrumLevelAlarm")),
                  Map.entry(SimulationScenario.SensorFault, Set.of("LevelTransmitterAlarm")),
                  Map.entry(
                      SimulationScenario.CoolingLoss,
                      Set.of("WindingTemperatureAlarm", "BearingTemperatureAlarm")),
                  Map.entry(
                      SimulationScenario.PumpStall,
                      Set.of("CommandedStateAlarm", "DrumLevelAlarm")),
                  Map.entry(
                      SimulationScenario.LoadRejection,
                      Set.of("SteamPressureAlarm", "OutletTemperatureAlarm")),
                  Map.entry(SimulationScenario.FlameLoss, Set.of("PilotFlameAlarm")),
                  Map.entry(SimulationScenario.TankLeak, Set.of("LevelRateAlarm")),
                  Map.entry(SimulationScenario.HeaterFault, Set.of("TemperatureAlarm")),
                  Map.entry(SimulationScenario.CpuFault, Set.of("CpuDiagnosticAlarm")));
          assertEquals(expected.keySet(), Set.copyOf(PlantSimulation.SCENARIOS));

          for (SimulationScenario scenario : PlantSimulation.SCENARIOS) {
            simulation(client, "Start", Variant.ofEnum(scenario));
            // Sample at 1, 30 and 60 seconds to catch short-lived rate alarms and later limits.
            Set<String> active = new HashSet<>();
            for (int seconds : List.of(1, 29, 30)) {
              simulation(client, "Step", Variant.ofUInt32(uint(seconds)));
              for (AlarmSpec spec : ALL_ALARMS) {
                if (((AlarmCondition) condition(server, spec.conditionId())).isActive()) {
                  active.add(spec.conditionName());
                }
              }
            }
            assertEquals(expected.get(scenario), active, scenario.name());
            if (scenario == SimulationScenario.FeedLoss) {
              simulation(client, "ResetTrip");
            }
            simulation(client, "Recover");
            simulation(client, "Step", Variant.ofUInt32(uint(60)));
          }
          simulation(client, "SetCommsLoss", Variant.ofBoolean(true));
          simulation(client, "SetMode", Variant.ofEnum(SimulationMode.Off));

          for (AlarmSpec spec : ALL_ALARMS) {
            var alarm = (AlarmCondition) condition(server, spec.conditionId());
            assertTrue(alarm.isRetained(), spec.conditionName());
            assertFalse(alarm.isActive(), spec.conditionName());
          }
        });
  }

  // Other demo fragments also register DataTypes. They must not pull in the plant's types.
  @Test
  void omitsThePlantWhenDisabled(@TempDir Path tempDir) throws Exception {
    withServer(
        tempDir,
        ConfigFactory.parseMap(
            Map.of("address-space.alarms.enabled", false, "address-space.methods.enabled", true)),
        server -> {
          assertTrue(
              server
                  .getAddressSpaceManager()
                  .getManagedNode(nodeId(AlarmNodesFragment.ROOT_ID))
                  .isEmpty(),
              "Demo/Alarms exists even though the feature is disabled");

          assertTrue(
              server
                  .getAddressSpaceManager()
                  .getManagedNode(nodeId("Demo.Types.DemoRecord"))
                  .isPresent());
          for (String type : List.of("SimulationMode", "SimulationScenario", "SimulationPhase")) {
            assertTrue(
                server
                    .getAddressSpaceManager()
                    .getManagedNode(nodeId("Demo.Types." + type))
                    .isEmpty(),
                type);
          }

          for (AlarmSpec spec : ALL_ALARMS) {
            assertTrue(
                server.getConditionManager().findCondition(spec.conditionId()).isEmpty(),
                () ->
                    "condition registered even though the feature is disabled: "
                        + spec.conditionId());
          }
        });
  }

  // ---------------------------------------------------------------------------------------------
  // Harness
  // ---------------------------------------------------------------------------------------------

  @FunctionalInterface
  private interface ServerTest {
    void accept(OpcUaServer server) throws Exception;
  }

  @FunctionalInterface
  private interface ClientTest {
    void accept(OpcUaServer server, OpcUaClient client) throws Exception;
  }

  private static void withServer(Path tempDir, ServerTest test) throws Exception {
    withServer(tempDir, plantConfig(), test);
  }

  private static void withServer(Path tempDir, Config config, ServerTest test) throws Exception {
    OpcUaDemoServer demoServer = startServer(tempDir, config);
    try {
      test.accept(demoServer.getServer());
    } finally {
      demoServer.shutdown();
    }
  }

  private static void withServer(Path tempDir, ClientTest test) throws Exception {
    OpcUaDemoServer demoServer = startServer(tempDir, plantConfig());
    try {
      OpcUaClient client = OpcUaTestClient.create(demoServer.getServer());
      client.connect();
      try {
        test.accept(demoServer.getServer(), client);
      } finally {
        client.disconnect();
      }
    } finally {
      demoServer.shutdown();
    }
  }

  private static Config plantConfig() {
    return ConfigFactory.parseMap(Map.of("address-space.alarms.enabled", true));
  }

  private static OpcUaDemoServer startServer(Path tempDir, Config config) throws Exception {
    OpcUaDemoServer demoServer =
        OpcUaTestServerBuilder.builder().withDataDir(tempDir).withConfig(config).build();

    demoServer.startup();

    return demoServer;
  }

  private static OpcUaMonitoredItem eventItem(NodeId notifierId, Consumer<NodeId> onSourceNode) {

    OpcUaMonitoredItem item =
        OpcUaMonitoredItem.newEventItem(notifierId, eventTypeAndSourceFilter());
    item.setQueueSize(uint(1000));
    item.setEventValueListener((_, fields) -> {
      if (fields.length > 1 && fields[1].value() instanceof NodeId sourceNode) {
        onSourceNode.accept(sourceNode);
      }
    });

    return item;
  }

  /**
   * An event filter selecting EventType and SourceNode.
   *
   * <p>Both fields are declared on BaseEventType, which is also what the operands must name: select
   * operand validation resolves the browse path from the named type through forward hierarchical
   * References only, so naming a subtype like AlarmConditionType fails to resolve an inherited
   * field and yields a null value rather than an error.
   */
  private static EventFilter eventTypeAndSourceFilter() {
    return new EventFilter(
        new SimpleAttributeOperand[] {
          eventField(NodeIds.BaseEventType, "EventType"),
          eventField(NodeIds.BaseEventType, "SourceNode")
        },
        acceptAll());
  }

  /** An empty where clause, which accepts every event. A null one cannot be encoded. */
  private static ContentFilter acceptAll() {
    return new ContentFilter(new ContentFilterElement[] {});
  }

  private static SimpleAttributeOperand eventField(NodeId typeDefinitionId, String browseName) {
    return new SimpleAttributeOperand(
        typeDefinitionId,
        new QualifiedName[] {new QualifiedName(0, browseName)},
        AttributeId.Value.uid(),
        null);
  }

  /**
   * Assert that browsing {@code parentId} hierarchically finds {@code expectedId} by BrowseName.
   */
  private static void assertBrowsableChild(
      OpcUaClient client, NodeId parentId, String browseName, NodeId expectedId) throws Exception {

    BrowseResult result =
        client.browse(
            new BrowseDescription(
                parentId,
                BrowseDirection.Forward,
                NodeIds.HierarchicalReferences,
                true,
                uint(0),
                uint(BrowseResultMask.All.getValue())));

    assertTrue(
        result.getStatusCode().isGood(),
        () -> "browse of " + parentId + " failed: " + result.getStatusCode());

    List<ReferenceDescription> matches =
        references(result).stream()
            .filter(r -> browseName.equals(r.getBrowseName().name()))
            .toList();

    assertEquals(
        1,
        matches.size(),
        () ->
            "expected exactly one '%s' child of %s, browse returned: %s"
                .formatted(
                    browseName,
                    parentId,
                    references(result).stream().map(r -> r.getBrowseName().name()).toList()));

    assertEquals(
        expectedId,
        matches.getFirst().getNodeId().toNodeId(client.getNamespaceTable()).orElse(null),
        () -> "'%s' child of %s has an unexpected NodeId".formatted(browseName, parentId));
  }

  private static List<ReferenceDescription> references(BrowseResult result) {
    ReferenceDescription[] references = result.getReferences();
    return references != null ? List.of(references) : List.of();
  }

  private static void simulation(OpcUaClient client, String name, Variant... arguments)
      throws Exception {
    var request = new CallMethodRequest(nodeId(SIM), nodeId(SIM + "." + name), arguments);
    assertEquals(
        StatusCode.GOOD, client.call(List.of(request)).getResults()[0].getStatusCode(), name);
  }

  private static void awaitTrue(BooleanSupplier condition, String message)
      throws InterruptedException {

    long deadline = System.nanoTime() + TIMEOUT.toNanos();
    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.sleep(20);
    }

    throw new AssertionError(message + " (waited " + TIMEOUT + ")");
  }

  private static void assertReferencePair(
      OpcUaServer server, NodeId sourceId, NodeId referenceTypeId, NodeId targetId) {

    boolean forward =
        server.getAddressSpaceManager().getManagedReferences(sourceId).stream()
            .filter(Reference::isForward)
            .filter(r -> referenceTypeId.equals(r.getReferenceTypeId()))
            .anyMatch(r -> localNodeId(server, r).filter(targetId::equals).isPresent());

    boolean inverse =
        server.getAddressSpaceManager().getManagedReferences(targetId).stream()
            .filter(Reference::isInverse)
            .filter(r -> referenceTypeId.equals(r.getReferenceTypeId()))
            .anyMatch(r -> localNodeId(server, r).filter(sourceId::equals).isPresent());

    assertTrue(
        forward,
        () -> "missing forward %s: %s -> %s".formatted(referenceTypeId, sourceId, targetId));
    assertTrue(
        inverse,
        () -> "missing inverse %s: %s <- %s".formatted(referenceTypeId, sourceId, targetId));
  }

  private static Optional<NodeId> localNodeId(OpcUaServer server, Reference reference) {
    return reference.getTargetNodeId().toNodeId(server.getNamespaceTable());
  }

  private static Condition condition(OpcUaServer server, NodeId conditionId) {
    return server
        .getConditionManager()
        .findCondition(conditionId)
        .orElseThrow(() -> new AssertionError("condition not registered: " + conditionId));
  }

  private static UaNode managedNode(OpcUaServer server, NodeId nodeId) {
    return server
        .getAddressSpaceManager()
        .getManagedNode(nodeId)
        .orElseThrow(() -> new AssertionError("node not found: " + nodeId));
  }

  private static NodeId nodeId(String identifier) {
    return new NodeId(NAMESPACE_INDEX, identifier);
  }

  private record AlarmSpec(
      String equipmentId,
      String conditionName,
      Class<? extends Condition> conditionClass,
      Class<? extends ConditionTypeNode> nodeClass,
      NodeId eventType) {

    NodeId conditionId() {
      return nodeId(equipmentId + "." + conditionName);
    }
  }
}
