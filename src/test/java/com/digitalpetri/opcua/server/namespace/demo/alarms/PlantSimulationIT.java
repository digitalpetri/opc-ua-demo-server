package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static com.digitalpetri.opcua.server.namespace.demo.alarms.SimulationNodes.CONTROL_LEASE;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.digitalpetri.opcua.server.DemoConfigLimits;
import com.digitalpetri.opcua.server.OpcUaDemoServer;
import com.digitalpetri.opcua.server.OpcUaTestClient;
import com.digitalpetri.opcua.server.OpcUaTestServerBuilder;
import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import com.digitalpetri.opcua.server.namespace.demo.types.DemoTypesFragment;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationPhase;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.client.nodes.UaDataTypeNode;
import org.eclipse.milo.opcua.sdk.client.nodes.UaMethodNode;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaMonitoredItem;
import org.eclipse.milo.opcua.sdk.client.subscriptions.OpcUaSubscription;
import org.eclipse.milo.opcua.sdk.core.AccessLevel;
import org.eclipse.milo.opcua.sdk.core.ValueRanks;
import org.eclipse.milo.opcua.sdk.server.EndpointConfig;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig;
import org.eclipse.milo.opcua.sdk.server.Session;
import org.eclipse.milo.opcua.sdk.server.conditions.AlarmCondition;
import org.eclipse.milo.opcua.sdk.server.conditions.ConditionManager;
import org.eclipse.milo.opcua.sdk.server.identity.AnonymousIdentityValidator;
import org.eclipse.milo.opcua.sdk.server.methods.MethodInvocationHandler;
import org.eclipse.milo.opcua.sdk.server.model.objects.ShelvedStateMachineTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaNode;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.security.DefaultCertificateManager;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.transport.TransportProfile;
import org.eclipse.milo.opcua.stack.core.types.UaEnumeratedType;
import org.eclipse.milo.opcua.stack.core.types.builtin.ByteString;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.QualifiedName;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UInteger;
import org.eclipse.milo.opcua.stack.core.types.enumerated.MessageSecurityMode;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.eclipse.milo.opcua.stack.core.types.structured.Argument;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodRequest;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodResult;
import org.eclipse.milo.opcua.stack.core.types.structured.ContentFilter;
import org.eclipse.milo.opcua.stack.core.types.structured.ContentFilterElement;
import org.eclipse.milo.opcua.stack.core.types.structured.EnumDefinition;
import org.eclipse.milo.opcua.stack.core.types.structured.EnumField;
import org.eclipse.milo.opcua.stack.core.types.structured.EventFilter;
import org.eclipse.milo.opcua.stack.core.types.structured.ReadValueId;
import org.eclipse.milo.opcua.stack.core.types.structured.SimpleAttributeOperand;
import org.eclipse.milo.opcua.stack.core.types.structured.WriteValue;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransport;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransportConfig;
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
  private OpcUaServer leaseServer;
  private OpcUaClient client;
  private OpcUaSubscription subscription;

  private void connect() throws Exception {
    server =
        OpcUaTestServerBuilder.builder()
            .withDataDir(directory)
            .withConfig(ConfigFactory.parseMap(Map.of("address-space.alarms.enabled", true)))
            .build();
    server.startup();
    connect(server.getServer());
  }

  private void connect(OpcUaServer target) throws Exception {
    client = OpcUaTestClient.create(target);
    client.connect();
    subscription = new OpcUaSubscription(client, 20.0);
    subscription.create();
  }

  // Install the same plant with a clock the test controls, so a lease can end without waiting.
  private void connectWithClock(LongSupplier nanoClock) throws Exception {
    Config config = OpcUaTestServerBuilder.builder().buildTestConfig();
    EndpointConfig endpoint =
        EndpointConfig.newBuilder()
            .setTransportProfile(TransportProfile.TCP_UASC_UABINARY)
            .setBindAddress("localhost")
            .setBindPort(config.getInt("bind-port"))
            .setHostname("localhost")
            .setSecurityPolicy(SecurityPolicy.None)
            .setSecurityMode(MessageSecurityMode.None)
            .addTokenPolicies(OpcUaServerConfig.USER_TOKEN_POLICY_ANONYMOUS)
            .build();
    leaseServer =
        new OpcUaServer(
            OpcUaServerConfig.builder()
                .setApplicationUri("urn:eclipse:milo:test:lease-server")
                .setEndpoints(Set.of(endpoint))
                .setCertificateManager(new DefaultCertificateManager())
                .setIdentityValidator(AnonymousIdentityValidator.INSTANCE)
                .setLimits(new DemoConfigLimits())
                .build(),
            _ -> new OpcTcpServerTransport(OpcTcpServerTransportConfig.newBuilder().build()));
    leaseServer.getNamespaceTable().set(2, DemoNamespace.NAMESPACE_URI);

    var namespace = new DemoNamespace(leaseServer, config);
    leaseServer.addLifecycleParticipant(namespace);
    leaseServer.addLifecycleParticipant(new DemoTypesFragment(leaseServer, namespace, true, false));
    leaseServer.addLifecycleParticipant(new AlarmNodesFragment(leaseServer, namespace, nanoClock));
    leaseServer.startup().get(10, TimeUnit.SECONDS);

    connect(leaseServer);
  }

  // Finish the boot alarm so each isolated scenario starts with an empty retained set.
  private void manual() throws Exception {
    connect();
    Event high = monitor(id(PUMP)).refresh().get(VIBRATION);
    assertEquals(StatusCode.GOOD, action(high, NodeIds.AcknowledgeableConditionType_Acknowledge));
    setMode(SimulationMode.Manual);
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
  }

  @AfterEach
  void shutdown() throws Exception {
    try {
      if (client != null) client.disconnect();
    } finally {
      if (server != null) server.shutdown();
      if (leaseServer != null) leaseServer.shutdown().get(10, TimeUnit.SECONDS);
    }
  }

  // Part 3 §§5.8.2–5.8.3. A client can discover the choices from the DataType alone.
  // Keep the numeric contract independent of the server's Java enum declarations.
  @Test
  void simulationVariablesAndArgumentsShareDiscoverableEnumerations() throws Exception {
    connect();
    NodeId mode = assertEnumeration("Mode", "Off", "Manual", "Automatic");
    NodeId scenario =
        assertEnumeration(
            "Scenario",
            "None",
            "Vibration",
            "TankFill",
            "FeedLoss",
            "SensorFault",
            "CoolingLoss",
            "PumpStall",
            "LoadRejection",
            "FlameLoss",
            "TankLeak",
            "HeaterFault",
            "CpuFault");
    assertEnumeration("Phase", "Stopped", "Ready", "Running", "Holding", "Offline", "Recovering");

    assertArgument("SetMode", "mode", mode);
    assertArgument("Start", "scenario", scenario);
    assertChoices("AvailableModes", mode, 0, 1, 2);
    assertChoices("AvailableScenarios", scenario, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);

    // Exercise the Int32 representation a client with no generated Java types sends.
    assertEquals(StatusCode.GOOD, simulation("SetMode", Variant.ofInt32(1)));
    assertEquals(1, value(SIM + ".Mode"));
    assertEquals(StatusCode.GOOD, simulation("Start", Variant.ofInt32(4)));
    assertEquals(4, value(SIM + ".Scenario"));
    assertEquals(3, value(SIM + ".Phase"));
  }

  // A new subscriber can find the initial incident by refresh and discover the controls.
  @Test
  void automaticModeStartsWithVibrationAndTheSameControlsAsManual() throws Exception {
    connect();
    assertEquals(SimulationMode.Automatic.getValue(), value(SIM + ".Mode"));
    assertEquals(SimulationScenario.None.getValue(), value(SIM + ".Scenario"));
    assertEquals(SimulationPhase.Running.getValue(), value(SIM + ".Phase"));
    assertEquals(0, ((Number) read(id(SIM), AttributeId.EventNotifier).value().value()).intValue());
    for (String removed :
        List.of(
            PUMP + ".ForceTrip",
            PUMP + ".ResetTrip",
            PLC + ".ForceCommsLoss",
            BOILER + ".SimulationEnabled")) {
      assertEquals(
          StatusCode.of(StatusCodes.Bad_NodeIdUnknown),
          read(id(removed), AttributeId.NodeClass).statusCode());
    }

    for (String name :
        List.of(
            PUMP + ".CommandedState",
            TANK + ".TemperatureSetpoint",
            BOILER + ".TemperatureSetpoint",
            SIM + ".CanControl")) {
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
  void steppingInAutomaticModeEmitsFourEventsPerCycle() throws Exception {
    manual();
    Events plant = monitor(id(PLANT));
    assertTrue(plant.refresh().isEmpty());
    setMode(SimulationMode.Automatic);
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
    // Run through the last return to normal, stopping before the next cycle.
    for (int i = 0; i < 29; i++) {
      step(60);
    }
    step(15);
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
    assertEquals(Set.of(VIBRATION, LEVEL), plant.refresh().keySet());
  }

  // Part 9 §5.14.2. A link failure affects tank input quality without clearing the level
  // alarm. Each notifier must replay exactly its own part of the same incident.
  @Test
  void tankFillRetainsOneIdentityThroughOutageAndRenewedAcknowledgement() throws Exception {
    manual();
    Events root = monitor(NodeIds.Server);
    Events plant = monitor(id(PLANT));
    Events farm = monitor(id(FARM));
    Events tank = monitor(id(TANK));
    Events plc = monitor(id(PLC));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.TankFill));
    step(60);
    step(6);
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
    assertEquals(SimulationPhase.Holding.getValue(), value(SIM + ".Phase"));
    assertEquals(97.0, value(TANK + ".Level"));
    assertEquals(StatusCode.GOOD, action(peak, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertTrue(tank.next().acked());

    assertEquals(StatusCode.GOOD, simulation("SetCommsLoss", Variant.ofBoolean(true)));
    assertEquals(SimulationPhase.Offline.getValue(), value(SIM + ".Phase"));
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

    assertEquals(StatusCode.GOOD, simulation("SetCommsLoss", Variant.ofBoolean(false)));
    assertEquals(StatusCode.of(StatusCodes.Bad_WaitingForInitialData), quality("LevelRateAlarm"));
    step(1);
    assertEquals(SimulationPhase.Holding.getValue(), value(SIM + ".Phase"));
    Event restored = tank.next();
    assertTrue(restored.acked() && restored.active());
    assertEquals(StatusCode.GOOD, restored.quality());
    assertEquals(StatusCode.GOOD, quality("LevelRateAlarm"));
    Event link = plc.refresh().get(COMMS);
    assertFalse(link.active());
    assertFalse(link.acked());

    assertEquals(StatusCode.GOOD, simulation("Recover"));
    step(54);
    Event falling = tank.next();
    assertTrue(falling.high() && !falling.highHigh());
    assertEquals(500, falling.severity());
    assertEquals(900, falling.lastSeverity());
    assertFalse(falling.acked());
    Event inactive = tank.next();
    assertFalse(inactive.active());
    assertTrue(inactive.retain());
    assertEquals(900, inactive.lastSeverity());
    assertEquals(SimulationPhase.Ready.getValue(), value(SIM + ".Phase"));
    assertEquals(
        StatusCode.GOOD, action(inactive, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertFalse(tank.next().retain());
    assertEquals(StatusCode.GOOD, action(link, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertTrue(root.refresh().isEmpty());
  }

  // Part 9 §5.5.2. Quality describes the values behind the rest of the event. An event must not
  // report the excursion from before the outage as Good once a fresh reading contradicts it.
  @Test
  void leavingAnOutageNeverReportsTheOldExcursionWithGoodQuality() throws Exception {
    manual();
    Events tank = monitor(id(TANK));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.TankFill));
    step(60);
    step(6);
    assertTrue(tank.next().high());
    assertTrue(tank.next().highHigh());
    assertEquals(StatusCode.GOOD, simulation("SetCommsLoss", Variant.ofBoolean(true)));
    setMode(SimulationMode.Off);

    StatusCode noCommunication = StatusCode.of(StatusCodes.Bad_NoCommunication);
    Event lost = tank.next();
    assertEquals(noCommunication, lost.quality());
    assertTrue(lost.active());

    Event inactive = tank.next();
    assertEquals(noCommunication, inactive.quality());
    assertFalse(inactive.active());

    Event restored = tank.next();
    assertEquals(StatusCode.GOOD, restored.quality());
    assertFalse(restored.active());
    assertTrue(restored.retain());
    Map<NodeId, Event> retained = tank.refresh();
    assertEquals(Set.of(LEVEL), retained.keySet());
    assertEquals(restored.eventId(), retained.get(LEVEL).eventId());
  }

  // A stopped clock makes each intermediate quality observable without racing the next tick.
  @Test
  void restoringTheLinkDoesNotRepairAFailedTransmitter() throws Exception {
    manual();
    Events farm = monitor(id(FARM));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.SensorFault));
    assertEquals(StatusCode.GOOD, simulation("SetCommsLoss", Variant.ofBoolean(true)));
    assertEquals(StatusCode.GOOD, simulation("SetCommsLoss", Variant.ofBoolean(false)));
    assertEquals(SimulationPhase.Holding.getValue(), value(SIM + ".Phase"));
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
    assertEquals(SimulationPhase.Recovering.getValue(), value(SIM + ".Phase"));
    assertFalse(farm.refresh().get(SENSOR).active());
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(false)));
    awaitValue("Phase", SimulationPhase.Ready);
    assertEquals(StatusCode.GOOD, quality("LevelRateAlarm"));
  }

  // Part 9 §§5.5-5.7. Resetting equipment cannot finish a pending confirmation.
  @Test
  void tripActionsUseTheCurrentBranchAndPreserveOutstandingWork() throws Exception {
    manual();
    Events power = monitor(id(POWER));
    Events pump = monitor(id(PUMP));
    Events boiler = monitor(id(BOILER));
    assertEquals(INVALID, simulation("ResetTrip"));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.FeedLoss));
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
    step(32);
    assertEquals(SimulationPhase.Holding.getValue(), value(SIM + ".Phase"));
    assertEquals(Set.of(TRIP, DRUM), power.refresh().keySet());
    assertEquals(Set.of(DRUM), boiler.refresh().keySet());
    assertEquals(StatusCode.GOOD, simulation("ResetTrip"));
    assertEquals(false, value(PUMP + ".RunningState"));
    Event reset = pump.next();
    assertTrue(!reset.active() && reset.acked() && !reset.confirmed() && reset.retain());
    assertEquals(StatusCode.GOOD, simulation("Recover"));
    step(42);
    assertEquals(SimulationPhase.Ready.getValue(), value(SIM + ".Phase"));
    assertEquals(true, value(BOILER + ".FeedAvailable"));
    assertEquals(reset.eventId(), pump.refresh().get(TRIP).eventId());
    assertEquals(StatusCode.GOOD, action(reset, NodeIds.AcknowledgeableConditionType_Confirm));
    assertFalse(pump.next().retain());
    assertTrue(value(PUMP + ".AckLog").toString().contains("Confirm:"));
    assertTrue(pump.refresh().isEmpty());
    assertFalse(boiler.refresh().get(DRUM).active());

    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.FeedLoss));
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
    manual();
    Events pump = monitor(id(PUMP));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.FeedLoss));
    assertEquals(
        StatusCode.GOOD, action(pump.next(), NodeIds.AcknowledgeableConditionType_Acknowledge));
    Event firstAck = pump.next();
    assertFalse(firstAck.confirmed());
    assertEquals(StatusCode.GOOD, simulation("ResetTrip"));
    assertFalse(pump.next().active());
    assertEquals(StatusCode.GOOD, simulation("Recover"));
    step(20);
    assertEquals(SimulationPhase.Ready.getValue(), value(SIM + ".Phase"));

    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.FeedLoss));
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

  // A Method resolved before shutdown can still arrive after the final tick.
  @Test
  void lateCallCannotDriveAnUnregisteredCondition() throws Exception {
    manual();
    ConditionManager manager = server.getServer().getConditionManager();
    AlarmCondition trip = alarm(TRIP);
    Session session = server.getServer().getSessionManager().getAllSessions().getFirst();
    var start =
        (org.eclipse.milo.opcua.sdk.server.nodes.UaMethodNode)
            server
                .getServer()
                .getAddressSpaceManager()
                .getManagedNode(id(SIM + ".Start"))
                .orElseThrow();
    MethodInvocationHandler handler = start.getInvocationHandler(id(SIM));
    var request =
        new CallMethodRequest(
            id(SIM),
            start.getNodeId(),
            new Variant[] {Variant.ofEnum(SimulationScenario.FeedLoss)});
    client.disconnect();
    client = null;
    server.shutdown();
    server = null;
    assertTrue(manager.findCondition(TRIP).isEmpty());
    assertEquals(
        StatusCode.of(StatusCodes.Bad_Shutdown),
        handler.invoke(() -> Optional.of(session), request).getStatusCode());
    assertFalse(trip.isActive());
  }

  // Pausing a training exercise must not stop the SDK's real shelving timer.
  @Test
  void pauseKeepsConditionActionsAndRealShelvingTimersAvailable() throws Exception {
    manual();
    Events pump = monitor(id(PUMP));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.Vibration));
    step(15);
    assertEquals(SimulationPhase.Holding.getValue(), value(SIM + ".Phase"));
    Object elapsed = value(SIM + ".ElapsedSeconds");
    assertEquals(INVALID, start(client, SimulationScenario.FeedLoss));
    assertEquals(INVALID, simulation("SetCommsLoss", Variant.ofBoolean(true)));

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
    step(15);
    assertEquals(SimulationPhase.Ready.getValue(), value(SIM + ".Phase"));
    Event returned = pump.refresh().get(VIBRATION);
    assertFalse(returned.shelved());
    assertFalse(returned.active());
    assertFalse(returned.acked());
  }

  // Changing mode reuses the Condition and leaves a returned alarm available for Ack.
  @Test
  void offParksThePlantAndPreservesAnOutstandingAcknowledgement() throws Exception {
    connect();
    Events pump = monitor(id(PUMP));
    AlarmCondition original = alarm(VIBRATION);
    assertTrue(pump.refresh().get(VIBRATION).active());
    setMode(SimulationMode.Off);
    assertEquals(SimulationPhase.Stopped.getValue(), value(SIM + ".Phase"));
    assertEquals(2.0, value(PUMP + ".Vibration"));
    Event inactive = pump.next();
    assertFalse(inactive.active());
    assertTrue(inactive.retain());
    assertEquals(inactive.eventId(), pump.refresh().get(VIBRATION).eventId());
    assertEquals(INVALID, simulation("SetPaused", Variant.ofBoolean(true)));
    assertEquals(INVALID, start(client, SimulationScenario.Vibration));
    setMode(SimulationMode.Manual);
    assertEquals(original, alarm(VIBRATION));
    assertEquals(inactive.eventId(), pump.refresh().get(VIBRATION).eventId());
    assertEquals(
        StatusCode.GOOD, action(inactive, NodeIds.AcknowledgeableConditionType_Acknowledge));
    assertTrue(pump.refresh().isEmpty());
  }

  // An invalid request or retry must never silently move a client past a limit.
  @Test
  void invalidCommandsAndSameModeRequestsDoNotRestartTheCurrentScene() throws Exception {
    manual();
    assertInvalidArgument("SetMode", Variant.ofString("Manual"), StatusCodes.Bad_TypeMismatch);
    assertInvalidArgument("SetMode", Variant.NULL_VALUE, StatusCodes.Bad_TypeMismatch);
    assertInvalidArgument(
        "SetMode", Variant.ofInt32Array(new int[] {1}), StatusCodes.Bad_TypeMismatch);
    assertInvalidArgument("SetMode", Variant.ofUInt32(uint(1)), StatusCodes.Bad_TypeMismatch);
    assertInvalidArgument("SetMode", Variant.ofInt32(-1), StatusCodes.Bad_OutOfRange);
    assertInvalidArgument("SetMode", Variant.ofInt32(3), StatusCodes.Bad_OutOfRange);
    assertInvalidArgument("Start", Variant.ofString("TankFill"), StatusCodes.Bad_TypeMismatch);
    assertInvalidArgument(
        "Start", Variant.ofEnum(SimulationScenario.None), StatusCodes.Bad_OutOfRange);
    assertInvalidArgument("Start", Variant.ofInt32(12), StatusCodes.Bad_OutOfRange);
    assertEquals(INVALID, simulation("Step", Variant.ofUInt32(uint(1))));
    assertEquals(StatusCode.GOOD, start(client, SimulationScenario.TankFill));
    for (int seconds : List.of(0, 61)) {
      assertInvalidArgument("Step", Variant.ofUInt32(uint(seconds)), StatusCodes.Bad_OutOfRange);
    }
    step(30);
    setMode(SimulationMode.Manual);
    assertEquals(true, value(SIM + ".Paused"));
    assertEquals(uint(30), value(SIM + ".ElapsedSeconds"));
    assertEquals(85.0, value(TANK + ".Level"));
    assertEquals(INVALID, start(client, SimulationScenario.FeedLoss));
    assertEquals(INVALID, simulation("SetCommsLoss", Variant.ofBoolean(true)));
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(false)));
    assertEquals(INVALID, simulation("Step", Variant.ofUInt32(uint(1))));
  }

  // The Methods already reject an observer. Its readings must say so and never suggest a call
  // that will be denied. Both must follow a change of ownership on an existing monitored item.
  @Test
  void eachSessionSeesWhetherItCanControlThePlant() throws Exception {
    connect();
    BlockingQueue<Object> observed = monitorValue("CanControl");
    BlockingQueue<Object> actions = monitorValue("NextAction");
    assertEquals(true, observed.poll(10, TimeUnit.SECONDS));
    assertNotNull(actions.poll(10, TimeUnit.SECONDS));

    // A sampled item can miss a transient instruction intended only for the new owner.
    // Also read as the observer at each publication during the claim.
    Session observer = server.getServer().getSessionManager().getAllSessions().getFirst();
    var hints = new LinkedBlockingQueue<Object>();
    UaNode nextAction =
        server
            .getServer()
            .getAddressSpaceManager()
            .getManagedNode(id(SIM + ".NextAction"))
            .orElseThrow();
    nextAction.addAttributeObserver((node, attribute, _) -> {
      if (attribute == AttributeId.Value) {
        DataValue hint = (DataValue) node.getAttribute(() -> Optional.of(observer), attribute);
        hints.add(hint.value().value());
      }
    });

    OpcUaClient owner = OpcUaTestClient.create(server.getServer());
    owner.connect();
    try {
      assertEquals(
          StatusCode.GOOD,
          call(owner, id(SIM), id(SIM + ".SetMode"), Variant.ofEnum(SimulationMode.Manual)));
      assertEquals(false, observed.poll(10, TimeUnit.SECONDS));
      assertControl(client, false);
      assertControl(owner, true);

      String ownerAction = read(owner, "NextAction").value().value().toString();
      String observerAction = value(SIM + ".NextAction").toString();
      assertTrue(ownerAction.contains("Call Start"), ownerAction);
      assertTrue(observerAction.contains("CanControl"), observerAction);
      assertFalse(observerAction.contains("Call Start"), observerAction);
      assertTrue(hints.contains(observerAction));
      assertFalse(hints.contains(ownerAction));
      assertEquals(observerAction, actions.poll(10, TimeUnit.SECONDS));
      assertEquals(
          StatusCode.of(StatusCodes.Bad_UserAccessDenied),
          start(client, SimulationScenario.Vibration));

      assertEquals(
          StatusCode.GOOD,
          call(owner, id(SIM), id(SIM + ".SetMode"), Variant.ofEnum(SimulationMode.Automatic)));
      assertEquals(true, observed.poll(10, TimeUnit.SECONDS));
      assertControl(client, true);
      assertControl(owner, true);
      assertEquals(
          read(owner, "NextAction").value().value(), read(client, "NextAction").value().value());
    } finally {
      owner.disconnect();
    }
  }

  // An abandoned but connected client must not hold the public plant. Neither failed commands
  // nor Condition actions show that anyone is still operating the simulation.
  @Test
  void onlySuccessfulSimulationCommandsRenewTheControlLease() throws Exception {
    var clock = new AtomicLong();
    connectWithClock(clock::get);
    OpcUaClient observer = OpcUaTestClient.create(leaseServer);
    observer.connect();
    try {
      setMode(SimulationMode.Manual);
      assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
      Event vibration = monitor(id(PUMP)).refresh().get(VIBRATION);

      clock.addAndGet(CONTROL_LEASE.minusMinutes(1).toNanos());
      assertControl(observer, false);
      assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));

      clock.addAndGet(CONTROL_LEASE.minusMinutes(1).toNanos());
      assertControl(observer, false);
      assertEquals(INVALID, simulation("ResetTrip"));
      assertEquals(
          StatusCode.GOOD, action(vibration, NodeIds.AcknowledgeableConditionType_Acknowledge));
      assertEquals(StatusCode.GOOD, call(client, VIBRATION, NodeIds.ConditionType_Disable));

      clock.addAndGet(TimeUnit.MINUTES.toNanos(1));
      assertControl(observer, true);
      assertFalse(read(observer, "NextAction").value().value().toString().contains("Call Start"));
      awaitValue("Mode", SimulationMode.Automatic);
      assertEquals(false, value(SIM + ".Paused"));
      assertTrue(
          monitor(id(PUMP)).refresh().get(VIBRATION).active(),
          "Expiry must re-enable a Condition disabled by the previous controller");
    } finally {
      observer.disconnect();
    }
  }

  // Neither Off nor a paused cycle advances the plant. The lease must end there too, whether a
  // tick or another visitor's command discovers it first.
  @Test
  void expiredControlReturnsStationaryScenesToAutomatic() throws Exception {
    var clock = new AtomicLong();
    connectWithClock(clock::get);
    setMode(SimulationMode.Off);
    clock.addAndGet(CONTROL_LEASE.toNanos());
    awaitValue("Mode", SimulationMode.Automatic);
    assertEquals(SimulationPhase.Running.getValue(), value(SIM + ".Phase"));

    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
    step(60);
    clock.addAndGet(CONTROL_LEASE.toNanos());
    OpcUaClient visitor = OpcUaTestClient.create(leaseServer);
    visitor.connect();
    try {
      assertEquals(
          StatusCode.GOOD,
          call(visitor, id(SIM), id(SIM + ".SetMode"), Variant.ofEnum(SimulationMode.Automatic)));
      assertEquals(false, value(SIM + ".Paused"));
      assertTrue(((Number) value(SIM + ".ElapsedSeconds")).intValue() >= 60);
    } finally {
      visitor.disconnect();
    }
  }

  // Competing claims must be serialized with the actual mode change.
  @Test
  void onlyOneSessionCanTakeControlOfThePlant() throws Exception {
    connect();
    OpcUaClient other = OpcUaTestClient.create(server.getServer());
    other.connect();
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      var first =
          executor.submit(() -> simulation("SetMode", Variant.ofEnum(SimulationMode.Manual)));
      var second =
          executor.submit(
              () -> call(other, id(SIM), id(SIM + ".SetMode"), Variant.ofEnum(SimulationMode.Off)));
      assertEquals(
          Set.of(StatusCode.GOOD, StatusCode.of(StatusCodes.Bad_UserAccessDenied)),
          Set.of(first.get(), second.get()));
      assertEquals(
          (first.get().isGood() ? SimulationMode.Manual : SimulationMode.Off).getValue(),
          value(SIM + ".Mode"));
    } finally {
      other.disconnect();
    }
  }

  // A visitor must be able to release control without waiting for a Session timeout.
  @Test
  void selectingAutomaticReleasesControlAndResumesThePausedCycle() throws Exception {
    connect();
    assertEquals(StatusCode.GOOD, simulation("SetPaused", Variant.ofBoolean(true)));
    step(60);
    setMode(SimulationMode.Automatic);
    assertEquals(false, value(SIM + ".Paused"));
    assertTrue(((Number) value(SIM + ".ElapsedSeconds")).intValue() >= 60);

    OpcUaClient other = OpcUaTestClient.create(server.getServer());
    other.connect();
    try {
      assertEquals(
          StatusCode.GOOD,
          call(other, id(SIM), id(SIM + ".SetMode"), Variant.ofEnum(SimulationMode.Off)));
      assertEquals(SimulationPhase.Stopped.getValue(), value(SIM + ".Phase"));
    } finally {
      other.disconnect();
    }
    awaitValue("Mode", SimulationMode.Automatic);
    assertEquals(SimulationPhase.Running.getValue(), value(SIM + ".Phase"));
  }

  // A disconnected controller must not leave a disabled Condition in Automatic mode.
  @Test
  void anotherSessionCanAcknowledgeAndRegainsControlAfterTheOwnerDisconnects() throws Exception {
    connect();
    Events pump = monitor(id(PUMP));
    OpcUaClient owner = OpcUaTestClient.create(server.getServer());
    owner.connect();
    try {
      assertEquals(
          StatusCode.GOOD,
          call(owner, id(SIM), id(SIM + ".SetMode"), Variant.ofEnum(SimulationMode.Manual)));
      assertEquals(
          StatusCode.GOOD, call(owner, id(SIM), id(SIM + ".SetPaused"), Variant.ofBoolean(true)));
      assertEquals(false, read(id(SIM + ".SetMode"), AttributeId.UserExecutable).value().value());
      assertEquals(
          StatusCode.of(StatusCodes.Bad_UserAccessDenied),
          simulation("SetMode", Variant.ofEnum(SimulationMode.Automatic)));
      assertEquals(
          StatusCode.of(StatusCodes.Bad_UserAccessDenied),
          call(client, VIBRATION, NodeIds.ConditionType_Disable));
      assertEquals(
          StatusCode.GOOD,
          action(pump.refresh().get(VIBRATION), NodeIds.AcknowledgeableConditionType_Acknowledge));
      assertEquals(StatusCode.GOOD, call(owner, VIBRATION, NodeIds.ConditionType_Disable));
      assertEquals(
          StatusCode.of(StatusCodes.Bad_UserAccessDenied),
          call(client, VIBRATION, NodeIds.ConditionType_Enable));
      assertFalse(alarm(VIBRATION).isEnabled());
    } finally {
      owner.disconnect();
    }
    awaitValue("Mode", SimulationMode.Automatic);
    assertEquals(false, value(SIM + ".Paused"));
    assertEquals(true, read(id(SIM + ".SetMode"), AttributeId.UserExecutable).value().value());
    assertTrue(pump.refresh().get(VIBRATION).active());
    setMode(SimulationMode.Manual);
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

  private static DataValue read(OpcUaClient client, String name) throws Exception {
    return client.readValue(0.0, TimestampsToReturn.Both, id(SIM + "." + name));
  }

  private static void assertControl(OpcUaClient client, boolean expected) throws Exception {
    var executable =
        new ReadValueId(id(SIM + ".SetMode"), AttributeId.UserExecutable.uid(), null, null);
    assertEquals(expected, read(client, "CanControl").value().value());
    assertEquals(
        expected,
        client
            .read(0.0, TimestampsToReturn.Neither, List.of(executable))
            .getResults()[0]
            .value()
            .value());
  }

  private BlockingQueue<Object> monitorValue(String name) throws Exception {
    var values = new LinkedBlockingQueue<Object>();
    OpcUaMonitoredItem item = OpcUaMonitoredItem.newDataItem(id(SIM + "." + name));
    item.setDataValueListener((_, data) -> values.add(data.value().value()));
    subscription.addMonitoredItems(List.of(item));
    subscription.synchronizeMonitoredItems();
    assertTrue(item.getCreateResult().orElseThrow().isGood());
    return values;
  }

  private Object value(String path) throws Exception {
    DataValue data = read(id(path), AttributeId.Value);
    assertEquals(StatusCode.GOOD, data.statusCode(), path);
    return data.value().value();
  }

  private NodeId assertEnumeration(String variable, String... names) throws Exception {
    NodeId variableId = id(SIM + "." + variable);
    NodeId typeId = (NodeId) read(variableId, AttributeId.DataType).value().value();
    assertEquals(id("Demo.Types.Simulation" + variable), typeId);
    assertEquals(ValueRanks.Scalar, read(variableId, AttributeId.ValueRank).value().value());
    assertTrue(client.getDataTypeTree().isEnumType(typeId));

    var type = (UaDataTypeNode) client.getAddressSpace().getNode(typeId);
    assertEquals("Simulation" + variable, type.getBrowseName().name());
    assertFalse(type.getIsAbstract());
    EnumDefinition definition =
        assertInstanceOf(EnumDefinition.class, type.readDataTypeDefinition());
    EnumField[] fields = definition.getFields();
    LocalizedText[] labels = type.readEnumStringsAsync().get();
    assertEquals(names.length, fields.length);
    assertEquals(names.length, labels.length);
    for (int code = 0; code < names.length; code++) {
      assertEquals((long) code, fields[code].getValue());
      assertEquals(names[code], fields[code].getName());
      assertEquals(names[code], labels[code].text());
      assertEquals(labels[code], fields[code].getDisplayName());
    }
    return typeId;
  }

  private void assertArgument(String method, String name, NodeId typeId) throws Exception {
    var node = (UaMethodNode) client.getAddressSpace().getNode(id(SIM + "." + method));
    Argument[] arguments = node.readInputArgumentsAsync().get();
    assertEquals(1, arguments.length);
    assertEquals(name, arguments[0].getName());
    assertEquals(typeId, arguments[0].getDataType());
    assertEquals(ValueRanks.Scalar, arguments[0].getValueRank());
  }

  private void assertChoices(String name, NodeId typeId, Integer... expected) throws Exception {
    NodeId choices = id(SIM + "." + name);
    assertEquals(typeId, read(choices, AttributeId.DataType).value().value());
    assertEquals(ValueRanks.OneDimension, read(choices, AttributeId.ValueRank).value().value());
    assertArrayEquals(
        new UInteger[] {uint(expected.length)},
        (UInteger[]) read(choices, AttributeId.ArrayDimensions).value().value());
    assertArrayEquals(expected, (Integer[]) value(SIM + "." + name));
  }

  // Part 4 §5.12.2. Call reports the specific error on the offending input.
  private void assertInvalidArgument(String method, Variant input, long expected) throws Exception {
    var request = new CallMethodRequest(id(SIM), id(SIM + "." + method), new Variant[] {input});
    CallMethodResult result = client.call(List.of(request)).getResults()[0];
    assertEquals(StatusCode.of(StatusCodes.Bad_InvalidArgument), result.getStatusCode());
    assertArrayEquals(new StatusCode[] {StatusCode.of(expected)}, result.getInputArgumentResults());
  }

  private void awaitValue(String field, UaEnumeratedType expected) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
    while (System.nanoTime() < deadline) {
      if (value(SIM + "." + field).equals(expected.getValue())) return;
      Thread.sleep(20);
    }
    assertEquals(expected.getValue(), value(SIM + "." + field));
  }

  private void setMode(SimulationMode mode) throws Exception {
    assertEquals(StatusCode.GOOD, simulation("SetMode", Variant.ofEnum(mode)));
    assertEquals(mode.getValue(), value(SIM + ".Mode"));
  }

  private void step(int seconds) throws Exception {
    assertEquals(StatusCode.GOOD, simulation("Step", Variant.ofUInt32(uint(seconds))));
    assertEquals(true, value(SIM + ".Paused"));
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

  private static StatusCode start(OpcUaClient client, SimulationScenario scenario)
      throws Exception {
    return call(client, id(SIM), id(SIM + ".Start"), Variant.ofEnum(scenario));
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
