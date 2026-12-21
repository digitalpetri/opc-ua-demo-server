package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.OpcUaDemoServer;
import com.digitalpetri.opcua.server.OpcUaTestClient;
import com.digitalpetri.opcua.server.OpcUaTestServerBuilder;
import com.typesafe.config.ConfigFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.server.AccessContext;
import org.eclipse.milo.opcua.sdk.server.conditions.AlarmCondition;
import org.eclipse.milo.opcua.sdk.server.conditions.ConditionManager;
import org.eclipse.milo.opcua.sdk.server.model.objects.ShelvedStateMachineTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaNode;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.builtin.ByteString;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodRequest;
import org.eclipse.milo.opcua.stack.core.types.structured.ContentFilter;
import org.eclipse.milo.opcua.stack.core.types.structured.ContentFilterElement;
import org.eclipse.milo.opcua.stack.core.types.structured.EventFilter;
import org.eclipse.milo.opcua.stack.core.types.structured.ReadValueId;
import org.eclipse.milo.opcua.stack.core.types.structured.SimpleAttributeOperand;
import org.eclipse.milo.opcua.stack.core.types.structured.WriteValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercise the same controls, events and retained keys that a remote operator sees. */
class PlantSimulationIT {
  private static final String SIM = "Demo.Alarms.Simulation";
  private static final String PLANT = AlarmNodesFragment.PLANT_ID;
  private static final String POWER = AlarmNodesFragment.POWER_HOUSE_ID;
  private static final String FARM = AlarmNodesFragment.TANK_FARM_ID;
  private static final String PUMP = POWER + ".P-101";
  private static final String BOILER = POWER + ".B-100";
  private static final String TANK = FARM + ".TK-200";
  private static final String PLC = FARM + ".PLC-01";
  private static final NodeId TRIP = id(PUMP + ".OverloadTripAlarm");
  private static final NodeId VIBRATION = id(PUMP + ".VibrationAlarm");
  private static final NodeId DRUM = id(BOILER + ".DrumLevelAlarm");
  private static final NodeId LEVEL = id(TANK + ".LevelAlarm");
  private static final NodeId SENSOR = id(TANK + ".LevelTransmitterAlarm");
  private static final NodeId COMMS = id(PLC + ".CommunicationAlarm");
  private static final StatusCode INVALID = StatusCode.of(StatusCodes.Bad_InvalidState);

  @TempDir Path directory;
  private OpcUaDemoServer server;
  private OpcUaClient client;
  private OpcUaSubscription subscription;

  private void connect(String profile, String interval) throws Exception {
    server =
        OpcUaTestServerBuilder.builder()
            .withDataDir(directory)
            .withConfig(
                ConfigFactory.parseMap(
                    Map.of(
                        "address-space.alarms.enabled", true,
                        "address-space.alarms.profile", profile,
                        "address-space.alarms.tick-interval", interval)))
            .build();
    server.startup();
    client = OpcUaTestClient.create(server.getServer());
    client.connect();
    subscription = new OpcUaSubscription(client, 20.0);
    subscription.create();
  }

  @AfterEach
  void shutdown() throws Exception {
    try {
      if (client != null) client.disconnect();
    } finally {
      if (server != null) server.shutdown();
    }
  }

  // A late subscriber gets the boot sample by refresh before the first scheduled tick.
  @Test
  void unattendedTourStartsAtHighAndVisitorsCannotStopIt() throws Exception {
    connect("tour", "1 hour");
    assertEquals("Tour", value(SIM + ".Scenario"));
    assertEquals(uint(0), value(SIM + ".ElapsedSeconds"));
    assertEquals(4.5, value(PUMP + ".Vibration"));
    assertEquals(0, ((Number) read(id(SIM), AttributeId.EventNotifier).value().value()).intValue());
    for (String child : List.of("Start", "Recover", "SetPaused", "AvailableScenarios")) {
      assertEquals(
          StatusCode.of(StatusCodes.Bad_NodeIdUnknown),
          read(id(SIM + "." + child), AttributeId.NodeClass).statusCode());
    }

    for (String name :
        List.of(
            PUMP + ".ForceTrip",
            PUMP + ".ResetTrip",
            PLC + ".ForceCommsLoss",
            BOILER + ".SimulationEnabled",
            PUMP + ".CommandedState",
            TANK + ".TemperatureSetpoint",
            BOILER + ".TemperatureSetpoint")) {
      for (AttributeId attribute : List.of(AttributeId.AccessLevel, AttributeId.UserAccessLevel)) {
        assertEquals(
            AccessLevel.toValue(AccessLevel.READ_ONLY), read(id(name), attribute).value().value());
      }
      assertTrue(
          write(name, name.endsWith("Setpoint") ? Variant.ofDouble(50) : Variant.ofBoolean(true))
              .isBad());
    }

    Events plant = monitor(id(PLANT));
    Event high = plant.refresh().get(VIBRATION);
    assertNotNull(high);
    assertEquals(id(PUMP), high.source());
    assertEquals(id(PUMP + ".Vibration"), high.input());
    assertEquals(NodeIds.MaintenanceConditionClassType, high.conditionClass());
    assertEquals(NodeId.NULL_VALUE, high.branch());
    assertTrue(high.active());
    assertEquals(500, high.severity());
    for (NodeId condition : List.of(VIBRATION, TRIP, LEVEL, DRUM, COMMS)) {
      assertEquals(
          StatusCode.of(StatusCodes.Bad_UserAccessDenied),
          call(client, condition, NodeIds.ConditionType_Disable));
    }
    assertEquals(StatusCode.GOOD, action(high, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertTrue(plant.refresh().get(VIBRATION).acked());
  }

  // Capture the actual SDK transitions. Ten cycles should never accumulate an unrelated row.
  @Test
  void manualTourEmitsOnlyTheFourExpectedEventsPerCycle() throws Exception {
    connect("manual", "5 ms");
    Events plant = monitor(id(PLANT));
    assertTrue(plant.refresh().isEmpty());
    assertEquals(StatusCode.GOOD, start(client, "Tour"));
    for (int cycle = 0; cycle < 10; cycle++) {
      for (NodeId alarm : List.of(VIBRATION, LEVEL)) {
        Event raised = plant.next();
        assertEquals(alarm, raised.id());
        assertTrue(raised.active());
        assertEquals(500, raised.severity());
        Event returned = plant.next();
        assertEquals(alarm, returned.id());
        assertFalse(returned.active());
        assertTrue(returned.retain());
        assertFalse(returned.acked());
      }
    }
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
    assertEquals(Set.of(VIBRATION, LEVEL), plant.refresh().keySet());
  }

  // Part 9 §5.14.2. A link failure affects tank input quality without clearing the level
  // alarm. Each notifier must replay exactly its own part of the same incident.
  @Test
  void tankFillRetainsOneIdentityThroughOutageAndRenewedAcknowledgement() throws Exception {
    connect("manual", "15 ms");
    Events root = monitor(NodeIds.Server);
    Events plant = monitor(id(PLANT));
    Events farm = monitor(id(FARM));
    Events tank = monitor(id(TANK));
    Events plc = monitor(id(PLC));
    assertEquals(StatusCode.GOOD, start(client, "TankFill"));
    Event high = tank.next();
    Event peak = tank.next();
    assertEquals(LEVEL, high.id());
    assertEquals(LEVEL, peak.id());
    assertEquals(id(TANK + ".Level"), peak.input());
    assertEquals(NodeIds.ProcessConditionClassType, peak.conditionClass());
    assertEquals(500, high.severity());
    assertTrue(high.high());
    assertFalse(high.highHigh());
    assertEquals(900, peak.severity());
    assertEquals(500, peak.lastSeverity());
    assertTrue(peak.high() && peak.highHigh());
    awaitPhase("Holding");
    assertEquals(97.0, value(TANK + ".Level"));
    assertEquals(StatusCode.GOOD, action(peak, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertTrue(tank.next().acked());

    assertEquals(StatusCode.GOOD, force("ForceCommsLoss", true));
    assertEquals("Offline", value(SIM + ".Phase"));
    assertEquals(INVALID, simulation("Recover"));
    for (String variable :
        List.of("Level", "Temperature", "LevelTransmitterHealthy", "MakeupValvePosition")) {
      assertBadInput(variable, StatusCodes.Bad_CommunicationError);
    }
    for (String name :
        List.of("LevelAlarm", "LevelRateAlarm", "TemperatureAlarm", "LevelTransmitterAlarm")) {
      assertEquals(StatusCode.of(StatusCodes.Bad_NoCommunication), quality(name));
    }

    Event unavailable = tank.next();
    assertTrue(unavailable.active() && unavailable.acked());
    assertEquals(StatusCode.of(StatusCodes.Bad_NoCommunication), unavailable.quality());
    for (Events events : List.of(root, plant, farm)) {
      Map<NodeId, Event> replay = events.refresh();
      assertEquals(Set.of(LEVEL, COMMS), replay.keySet());
      assertEquals(unavailable.eventId(), replay.get(LEVEL).eventId());
      assertEquals(unavailable.time(), replay.get(LEVEL).time());
      assertEquals(StatusCode.GOOD, replay.get(COMMS).quality());
      assertTrue(replay.get(COMMS).active());
    }
    assertEquals(Set.of(COMMS), plc.refresh().keySet());
    assertEquals(Set.of(LEVEL), tank.refresh().keySet());

    assertEquals(StatusCode.GOOD, force("ForceCommsLoss", false));
    awaitPhase("Holding");
    Event restored = tank.next();
    assertTrue(restored.acked() && restored.active());
    assertEquals(StatusCode.GOOD, restored.quality());
    assertEquals(StatusCode.GOOD, quality("LevelRateAlarm"));
    Event link = plc.refresh().get(COMMS);
    assertFalse(link.active());
    assertFalse(link.acked());

    assertEquals(StatusCode.GOOD, simulation("Recover"));
    Event falling = tank.next();
    assertTrue(falling.high() && !falling.highHigh());
    assertEquals(500, falling.severity());
    assertEquals(900, falling.lastSeverity());
    assertFalse(falling.acked());
    Event inactive = tank.next();
    assertFalse(inactive.active());
    assertTrue(inactive.retain());
    assertEquals(900, inactive.lastSeverity());
    awaitPhase("Ready");
    assertEquals(
        StatusCode.GOOD, action(inactive, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertFalse(tank.next().retain());
    assertEquals(StatusCode.GOOD, action(link, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertTrue(root.refresh().isEmpty());
  }

  // A stopped clock makes each intermediate quality observable without racing the next tick.
  @Test
  void restoringTheLinkDoesNotRepairAFailedTransmitter() throws Exception {
    connect("manual", "1 hour");
    Events farm = monitor(id(FARM));
    assertEquals(StatusCode.GOOD, start(client, "SensorFault"));
    assertEquals(StatusCode.GOOD, force("ForceCommsLoss", true));
    assertEquals(StatusCode.GOOD, force("ForceCommsLoss", false));
    assertEquals("Holding", value(SIM + ".Phase"));
    assertEquals(false, value(TANK + ".LevelTransmitterHealthy"));
    assertEquals(45.0, value(TANK + ".Temperature"));
    assertBadInput("Level", StatusCodes.Bad_SensorFailure);
    assertEquals(StatusCode.of(StatusCodes.Bad_SensorFailure), quality("LevelAlarm"));
    assertEquals(StatusCode.of(StatusCodes.Bad_SensorFailure), quality("LevelRateAlarm"));
    assertEquals(StatusCode.GOOD, quality("TemperatureAlarm"));
    Event fault = farm.refresh().get(SENSOR);
    assertTrue(fault.active());
    assertEquals(StatusCode.GOOD, fault.quality());

    assertEquals(StatusCode.GOOD, simulation("Recover"));
    assertEquals(70.0, value(TANK + ".Level"));
    assertEquals(StatusCode.GOOD, quality("LevelAlarm"));
    assertEquals(StatusCode.of(StatusCodes.Bad_WaitingForInitialData), quality("LevelRateAlarm"));
    assertEquals(StatusCode.GOOD, simulation("Recover"));
    assertEquals("Recovering", value(SIM + ".Phase"));
    assertFalse(farm.refresh().get(SENSOR).active());
  }

  // Part 9 §§5.5-5.7. Resetting equipment cannot finish a pending confirmation.
  @Test
  void tripActionsUseTheCurrentBranchAndPreserveOutstandingWork() throws Exception {
    connect("manual", "15 ms");
    Events power = monitor(id(POWER));
    Events pump = monitor(id(PUMP));
    Events boiler = monitor(id(BOILER));
    assertEquals(INVALID, force("ResetTrip", true));
    assertEquals(StatusCode.GOOD, force("ForceTrip", true));
    assertEquals(false, value(PUMP + ".ForceTrip"));
    assertEquals(false, value(BOILER + ".FeedAvailable"));
    Event trip = pump.next();
    assertEquals(TRIP, trip.id());
    assertTrue(trip.active() && !trip.acked() && trip.confirmed());
    assertEquals(StatusCode.GOOD, action(trip, NodeIds.ConditionType_AddComment));
    Event comment = pump.next();
    assertEquals(
        StatusCode.GOOD, action(comment, NodeIds.AcknowledgeableConditionType_Acknowledge));
    Event ack = pump.next();
    assertTrue(ack.acked() && !ack.confirmed());
    assertEquals(
        StatusCode.of(StatusCodes.Bad_ConditionBranchAlreadyAcked),
        action(comment, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertEquals(INVALID, simulation("Recover"));
    awaitPhase("Holding");
    assertEquals(Set.of(TRIP, DRUM), power.refresh().keySet());
    assertEquals(Set.of(DRUM), boiler.refresh().keySet());
    assertEquals(StatusCode.GOOD, force("ResetTrip", true));
    assertEquals(false, value(PUMP + ".ResetTrip"));
    assertEquals(false, value(PUMP + ".RunningState"));
    Event reset = pump.next();
    assertTrue(!reset.active() && reset.acked() && !reset.confirmed() && reset.retain());
    assertEquals(StatusCode.GOOD, simulation("Recover"));
    awaitPhase("Ready");
    assertEquals(true, value(BOILER + ".FeedAvailable"));
    assertEquals(reset.eventId(), pump.refresh().get(TRIP).eventId());
    assertEquals(StatusCode.GOOD, action(reset, NodeIds.AcknowledgeableConditionType_Confirm));
    assertFalse(pump.next().retain());
    assertTrue(value(PUMP + ".AckLog").toString().contains("Confirm:"));
    assertTrue(pump.refresh().isEmpty());
    assertFalse(boiler.refresh().get(DRUM).active());

    assertEquals(StatusCode.GOOD, start(client, "FeedLoss"));
    Event second = pump.next();
    assertEquals(
        StatusCode.of(StatusCodes.Bad_ConditionBranchAlreadyAcked),
        action(trip, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertEquals(
        StatusCode.of(StatusCodes.Bad_EventIdUnknown),
        call(
            client,
            TRIP,
            NodeIds.AcknowledgeableConditionType_Acknowledge,
            Variant.of(ByteString.of(new byte[] {42})),
            Variant.of(LocalizedText.english("unknown"))));
    assertEquals(second.eventId(), pump.refresh().get(TRIP).eventId());
    assertFalse(second.acked());
  }

  // Milo 1.2.0 tracks one open confirmation on the current branch across a new trip.
  // Acknowledgement and confirmation have separate eligibility windows.
  @Test
  void anOpenConfirmationCanSpanTwoTrips() throws Exception {
    connect("manual", "15 ms");
    Events pump = monitor(id(PUMP));
    assertEquals(StatusCode.GOOD, force("ForceTrip", true));
    assertEquals(
        StatusCode.GOOD, action(pump.next(), NodeIds.AcknowledgeableConditionType_Acknowledge));
    Event firstAck = pump.next();
    assertFalse(firstAck.confirmed());
    assertEquals(StatusCode.GOOD, force("ResetTrip", true));
    assertFalse(pump.next().active());
    assertEquals(StatusCode.GOOD, simulation("Recover"));
    awaitPhase("Ready");

    assertEquals(StatusCode.GOOD, force("ForceTrip", true));
    Event second = pump.next();
    assertFalse(second.confirmed());
    assertEquals(StatusCode.GOOD, action(second, NodeIds.AcknowledgeableConditionType_Acknowledge));
    Event secondAck = pump.next();
    assertEquals(StatusCode.GOOD, action(firstAck, NodeIds.AcknowledgeableConditionType_Confirm));
    Event confirmed = pump.next();
    assertTrue(confirmed.active() && confirmed.confirmed() && confirmed.retain());
    assertEquals(
        StatusCode.of(StatusCodes.Bad_ConditionBranchAlreadyConfirmed),
        action(secondAck, NodeIds.AcknowledgeableConditionType_Confirm));
  }

  // Simulate a write resolved by the address space before teardown, but executed after the
  // fragment has drained the last tick. It must not activate a retired Condition.
  @Test
  void lateWriteCannotDriveAnUnregisteredCondition() throws Exception {
    connect("manual", "5 ms");
    ConditionManager manager = server.getServer().getConditionManager();
    AlarmCondition trip = alarm(TRIP);
    UaNode force =
        server
            .getServer()
            .getAddressSpaceManager()
            .getManagedNode(id(PUMP + ".ForceTrip"))
            .orElseThrow();
    client.disconnect();
    client = null;
    server.shutdown();
    server = null;
    assertTrue(manager.findCondition(TRIP).isEmpty());
    UaException error =
        assertThrows(
            UaException.class,
            () ->
                force.writeAttribute(
                    AccessContext.INTERNAL,
                    AttributeId.Value,
                    DataValue.valueOnly(Variant.ofBoolean(true))));
    assertEquals(StatusCode.of(StatusCodes.Bad_Shutdown), error.getStatusCode());
    assertFalse(trip.isActive());
  }

  // Pausing a training exercise must not stop the SDK's real shelving timer.
  @Test
  void pauseKeepsConditionActionsAndRealShelvingTimersAvailable() throws Exception {
    connect("manual", "15 ms");
    Events pump = monitor(id(PUMP));
    assertEquals(StatusCode.GOOD, start(client, "Vibration"));
    awaitPhase("Holding");
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
    Object elapsed = value(SIM + ".ElapsedSeconds");
    assertEquals(false, value(PUMP + ".SimulationEnabled"));
    assertEquals(INVALID, force("ForceTrip", true));
    assertEquals(INVALID, force("ForceCommsLoss", false));

    ShelvedStateMachineTypeNode shelving = alarm(VIBRATION).getShelvingState();
    assertNotNull(shelving);
    assertEquals(
        StatusCode.GOOD,
        call(
            client,
            shelving.getNodeId(),
            shelving.getTimedShelveMethodNode().getNodeId(),
            Variant.ofDouble(500)));
    assertTrue(pump.next().active());
    assertTrue(pump.next().shelved());
    assertFalse(pump.next().shelved());
    assertEquals(elapsed, value(SIM + ".ElapsedSeconds"));

    assertEquals(StatusCode.GOOD, call(client, VIBRATION, NodeIds.ConditionType_Disable));
    assertTrue(pump.refresh().isEmpty());
    assertEquals(StatusCode.GOOD, call(client, VIBRATION, NodeIds.ConditionType_Enable));
    assertTrue(pump.refresh().get(VIBRATION).active());
    assertEquals(
        StatusCode.GOOD,
        call(client, shelving.getNodeId(), shelving.getOneShotShelveMethodNode().getNodeId()));
    assertTrue(pump.refresh().get(VIBRATION).shelved());
    assertEquals(StatusCode.GOOD, simulation("Recover"));
    awaitPhase("Ready");
    Event returned = pump.refresh().get(VIBRATION);
    assertFalse(returned.shelved());
    assertFalse(returned.active());
    assertFalse(returned.acked());
  }

  @Test
  void conflictingSessionsCannotBothStartOrQueueAnOverride() throws Exception {
    connect("manual", "1 hour");
    assertArrayEquals(
        new String[] {"Vibration", "TankFill", "FeedLoss", "SensorFault", "Tour"},
        (String[]) value(SIM + ".AvailableScenarios"));
    assertEquals(StatusCode.of(StatusCodes.Bad_InvalidArgument), start(client, "tour"));
    assertEquals(StatusCode.of(StatusCodes.Bad_InvalidArgument), start(client, "None"));
    assertEquals("Ready", value(SIM + ".Phase"));
    assertEquals(
        StatusCode.of(StatusCodes.Bad_TypeMismatch),
        write(PUMP + ".ForceTrip", Variant.ofString("true")));
    assertTrue(write(PUMP + ".CommandedState", Variant.ofBoolean(false)).isBad());

    OpcUaClient other = OpcUaTestClient.create(server.getServer());
    other.connect();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = executor.submit(() -> start(client, "TankFill"));
      var second = executor.submit(() -> start(other, "Vibration"));
      assertEquals(Set.of(StatusCode.GOOD, INVALID), Set.of(first.get(), second.get()));
      assertEquals(first.get().isGood() ? "TankFill" : "Vibration", value(SIM + ".Scenario"));
    } finally {
      other.disconnect();
    }
    assertEquals(INVALID, force("ForceTrip", true));
    assertEquals(INVALID, force("ForceCommsLoss", true));
    assertEquals(StatusCode.GOOD, simulation("Recover"));
  }

  private static NodeId id(String path) {
    return new NodeId(2, path);
  }

  private AlarmCondition alarm(NodeId id) {
    return (AlarmCondition)
        server.getServer().getConditionManager().findCondition(id).orElseThrow();
  }

  private StatusCode quality(String name) {
    return alarm(id(TANK + "." + name)).getNode().getQuality();
  }

  private void assertBadInput(String name, long status) throws Exception {
    DataValue input = read(id(TANK + "." + name), AttributeId.Value);
    assertEquals(StatusCode.of(status), input.statusCode());
    assertNull(input.value().value());
  }

  private DataValue read(NodeId id, AttributeId attribute) throws Exception {
    var request = new ReadValueId(id, attribute.uid(), null, null);
    return client.read(0.0, TimestampsToReturn.Neither, List.of(request)).getResults()[0];
  }

  private Object value(String path) throws Exception {
    DataValue data = read(id(path), AttributeId.Value);
    assertEquals(StatusCode.GOOD, data.statusCode(), path);
    return data.value().value();
  }

  private void awaitPhase(String phase) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
    while (System.nanoTime() < deadline) {
      if (phase.equals(value(SIM + ".Phase"))) return;
      Thread.sleep(20);
    }
    assertEquals(phase, value(SIM + ".Phase"));
  }

  private StatusCode force(String name, boolean value) throws Exception {
    String parent = name.equals("ForceCommsLoss") ? PLC : PUMP;
    return write(parent + "." + name, Variant.ofBoolean(value));
  }

  private StatusCode write(String path, Variant value) throws Exception {
    var request =
        new WriteValue(id(path), AttributeId.Value.uid(), null, DataValue.valueOnly(value));
    return client.write(List.of(request)).getResults()[0];
  }

  private static StatusCode call(
      OpcUaClient client, NodeId object, NodeId method, Variant... inputs) throws Exception {
    return client
        .call(List.of(new CallMethodRequest(object, method, inputs)))
        .getResults()[0]
        .getStatusCode();
  }

  private StatusCode simulation(String name, Variant... inputs) throws Exception {
    return call(client, id(SIM), id(SIM + "." + name), inputs);
  }

  private static StatusCode start(OpcUaClient client, String name) throws Exception {
    return call(client, id(SIM), id(SIM + ".Start"), Variant.ofString(name));
  }

  private StatusCode action(Event event, NodeId method) throws Exception {
    return call(
        client,
        event.id(),
        method,
        Variant.of(event.eventId()),
        Variant.of(LocalizedText.english("Operator test")));
  }

  private Events monitor(NodeId notifier) throws Exception {
    var events = new Events(notifier);
    subscription.addMonitoredItems(List.of(events.item));
    subscription.synchronizeMonitoredItems();
    assertTrue(events.item.getCreateResult().orElseThrow().isGood());
    return events;
  }

  private final class Events {
    private final BlockingQueue<Event> queue = new LinkedBlockingQueue<>();
    private final OpcUaMonitoredItem item;

    Events(NodeId notifier) {
      item = OpcUaMonitoredItem.newEventItem(notifier, Event.filter());
      item.setQueueSize(uint(1000));
      item.setEventValueListener((_, fields) -> queue.add(new Event(fields)));
    }

    Event next() throws Exception {
      Event event = queue.poll(10, TimeUnit.SECONDS);
      assertNotNull(event, "Timed out waiting for an event");
      return event;
    }

    // Exact membership is checked at stable plateaus. Ignore any earlier live events before
    // RefreshStart. Each item receives only its own ConditionRefresh2 replay (Part 9 §5.5).
    Map<NodeId, Event> refresh() throws Exception {
      assertEquals(
          StatusCode.GOOD,
          call(
              client,
              NodeIds.ConditionType,
              NodeIds.ConditionType_ConditionRefresh2,
              Variant.of(subscription.getSubscriptionId().orElseThrow()),
              Variant.of(item.getMonitoredItemId().orElseThrow())));
      Event event;
      do {
        event = next();
      } while (!NodeIds.RefreshStartEventType.equals(event.type()));

      var retained = new HashMap<NodeId, Event>();
      while (!NodeIds.RefreshEndEventType.equals((event = next()).type())) {
        assertTrue(event.retain());
        assertEquals(NodeId.NULL_VALUE, event.branch());
        assertNull(retained.put(event.id(), event));
      }
      return retained;
    }
  }

  private record Event(Variant[] fields) {
    static EventFilter filter() {
      NodeId base = NodeIds.BaseEventType;
      NodeId condition = NodeIds.ConditionType;
      NodeId alarm = NodeIds.AlarmConditionType;
      NodeId ack = NodeIds.AcknowledgeableConditionType;
      NodeId limits = NodeIds.NonExclusiveLimitAlarmType;
      return new EventFilter(
          new SimpleAttributeOperand[] {
            field(base, "EventType"),
            field(base, "SourceNode"),
            field(condition),
            field(condition, "BranchId"),
            field(base, "EventId"),
            field(base, "Time"),
            field(condition, "Retain"),
            field(alarm, "ActiveState", "Id"),
            field(ack, "AckedState", "Id"),
            field(ack, "ConfirmedState", "Id"),
            field(base, "Severity"),
            field(condition, "LastSeverity"),
            field(condition, "Quality"),
            field(alarm, "InputNode"),
            field(condition, "ConditionClassId"),
            field(limits, "HighState", "Id"),
            field(limits, "HighHighState", "Id"),
            field(alarm, "SuppressedOrShelved")
          },
          new ContentFilter(new ContentFilterElement[0]));
    }

    private static SimpleAttributeOperand field(NodeId type, String... path) {
      QualifiedName[] names =
          Arrays.stream(path).map(name -> new QualifiedName(0, name)).toArray(QualifiedName[]::new);
      AttributeId attribute = path.length == 0 ? AttributeId.NodeId : AttributeId.Value;
      return new SimpleAttributeOperand(type, names, attribute.uid(), null);
    }

    NodeId type() {
      return (NodeId) fields[0].value();
    }

    NodeId source() {
      return (NodeId) fields[1].value();
    }

    NodeId id() {
      return (NodeId) fields[2].value();
    }

    NodeId branch() {
      return (NodeId) fields[3].value();
    }

    ByteString eventId() {
      return (ByteString) fields[4].value();
    }

    DateTime time() {
      return (DateTime) fields[5].value();
    }

    boolean retain() {
      return (Boolean) fields[6].value();
    }

    boolean active() {
      return (Boolean) fields[7].value();
    }

    boolean acked() {
      return (Boolean) fields[8].value();
    }

    boolean confirmed() {
      return (Boolean) fields[9].value();
    }

    int severity() {
      return ((Number) fields[10].value()).intValue();
    }

    int lastSeverity() {
      return ((Number) fields[11].value()).intValue();
    }

    StatusCode quality() {
      return (StatusCode) fields[12].value();
    }

    NodeId input() {
      return (NodeId) fields[13].value();
    }

    NodeId conditionClass() {
      return (NodeId) fields[14].value();
    }

    boolean high() {
      return (Boolean) fields[15].value();
    }

    boolean highHigh() {
      return (Boolean) fields[16].value();
    }

    boolean shelved() {
      return (Boolean) fields[17].value();
    }
  }
}
