package com.digitalpetri.opcua.server.namespace.demo.alarms;

import static com.digitalpetri.opcua.server.namespace.demo.Util.deriveChildNodeId;
import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.uint;

import com.digitalpetri.opcua.server.namespace.demo.alarms.PlantSimulation.Sample;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationMode;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationPhase;
import com.digitalpetri.opcua.server.namespace.demo.types.SimulationScenario;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.eclipse.milo.opcua.sdk.core.ValueRanks;
import org.eclipse.milo.opcua.sdk.server.AccessContext;
import org.eclipse.milo.opcua.sdk.server.Session;
import org.eclipse.milo.opcua.sdk.server.conditions.Condition;
import org.eclipse.milo.opcua.sdk.server.methods.AbstractMethodInvocationHandler;
import org.eclipse.milo.opcua.sdk.server.methods.InvalidArgumentException;
import org.eclipse.milo.opcua.sdk.server.nodes.UaMethodNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaObjectNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilter;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilterContext;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilters;
import org.eclipse.milo.opcua.stack.core.AttributeId;
import org.eclipse.milo.opcua.stack.core.NamespaceTable;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.UaException;
import org.eclipse.milo.opcua.stack.core.types.UaEnumeratedType;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UInteger;
import org.eclipse.milo.opcua.stack.core.types.structured.Argument;
import org.eclipse.milo.opcua.stack.core.types.structured.CallMethodRequest;
import org.jspecify.annotations.Nullable;

/** Runtime controls for one shared plant. All mutations pass through the fragment's tick lock. */
final class SimulationNodes {

  /** How long a session keeps control after its last successful Simulation command. */
  static final Duration CONTROL_LEASE = Duration.ofMinutes(15);

  private static final String OBSERVER_ACTION =
      "Another session controls the plant. You can still acknowledge alarms. "
          + "Wait for CanControl to become true before calling a Simulation Method.";

  private static final String RESUMING_ACTION =
      "The previous session's control has ended. The plant is returning to Automatic mode.";

  @FunctionalInterface
  interface Command {
    boolean apply() throws UaException;
  }

  @FunctionalInterface
  interface CommandHandler {
    void execute(Session session, Command command) throws UaException;
  }

  @FunctionalInterface
  private interface Method {
    boolean invoke(Variant[] inputs) throws UaException;
  }

  /** The controlling session and the monotonic time of its last successful command. */
  private record Control(Session session, long renewedAt) {}

  private final AlarmNodeFactory factory;
  private final List<EquipmentModel> models;
  private final CommandHandler commands;
  private final LongSupplier nanoClock;
  private final NodeId id;
  private final UaVariableNode mode;
  private final UaVariableNode scenario;
  private final UaVariableNode phase;
  private final UaVariableNode elapsed;
  private final UaVariableNode paused;
  private final UaVariableNode nextAction;
  private final UaVariableNode canControl;

  // Only the control record and immutable mode are consulted outside tickLock.
  private volatile PlantSimulation plant = new PlantSimulation(SimulationMode.Automatic);
  private volatile @Nullable Control control;
  private @Nullable Sample lastPublished;

  SimulationNodes(
      AlarmNodeFactory factory,
      NodeId parent,
      List<EquipmentModel> models,
      CommandHandler commands,
      LongSupplier nanoClock) {
    this.factory = factory;
    this.models = models;
    this.commands = commands;
    this.nanoClock = nanoClock;

    UaObjectNode simulation = factory.areaNode(parent, "Simulation");
    factory.addComponent(simulation, parent);
    simulation.setDescription(
        LocalizedText.english(
            "SetMode changes the shared plant. Select Automatic to release control. "
                + "Control also ends 15 minutes after the last successful command."));
    id = simulation.getNodeId();

    NamespaceTable namespaces = factory.nodeContext().getNamespaceTable();
    NodeId modeType = SimulationMode.TYPE_ID.toNodeId(namespaces).orElseThrow();
    NodeId scenarioType = SimulationScenario.TYPE_ID.toNodeId(namespaces).orElseThrow();
    NodeId phaseType = SimulationPhase.TYPE_ID.toNodeId(namespaces).orElseThrow();

    Sample initial = plant.sample();
    mode = factory.variable(id, "Mode", modeType, Variant.ofEnum(initial.mode()));
    scenario = factory.variable(id, "Scenario", scenarioType, Variant.ofEnum(initial.scenario()));
    phase = factory.variable(id, "Phase", phaseType, Variant.ofEnum(initial.phase()));
    elapsed =
        factory.variable(
            id, "ElapsedSeconds", NodeIds.UInt32, Variant.ofUInt32(uint(initial.elapsed())));
    paused = factory.booleanVariable(id, "Paused", initial.paused());
    nextAction = factory.stringVariable(id, "NextAction", initial.nextAction());
    canControl = factory.booleanVariable(id, "CanControl", true);
    canControl.setDescription(
        LocalizedText.english("Whether the reading session can call the Simulation Methods."));
    installSessionValues();

    // The advertised choices also constrain the corresponding Method. None is a valid
    // Scenario reading, but it cannot be started.
    SimulationMode[] modes = SimulationMode.values();
    SimulationScenario[] scenarios = PlantSimulation.SCENARIOS.toArray(SimulationScenario[]::new);
    factory.variable(id, "AvailableModes", modeType, new Variant(modes));
    factory.variable(id, "AvailableScenarios", scenarioType, new Variant(scenarios));

    method(
        "SetMode",
        "Select Automatic, Manual or Off. Changing mode resets process inputs and keeps operator work.",
        inputs -> setMode(enumValue(inputs[0], modes)),
        argument("mode", modeType, "The operating mode to select."));

    method(
        "Start",
        "Start a scenario from Manual Ready, including while paused.",
        inputs -> plant.start(enumValue(inputs[0], scenarios)),
        argument(
            "scenario", scenarioType, "The incident to start. None is a readback value only."));

    method(
        "SetPaused",
        "Pause the simulation clock. Commands and real-time shelving timers continue.",
        inputs -> plant.setPaused(flag(inputs)),
        argument("paused", NodeIds.Boolean, "True to pause, false to resume."));

    method(
        "Step",
        "Advance the paused simulation, evaluating every intermediate sample.",
        this::step,
        argument("seconds", NodeIds.UInt32, "1 to 60 simulated seconds. Stops at Ready."));

    method(
        "ResetTrip",
        "Release the P-101 trip latch. Call Recover to restart.",
        inputs -> plant.resetTrip());

    method(
        "SetCommsLoss",
        "Interrupt or restore PLC-01 tank telemetry in Manual.",
        inputs -> plant.setCommsLoss(flag(inputs)),
        argument("lost", NodeIds.Boolean, "True to interrupt, false to restore."));

    method(
        "Recover",
        "Restore normal operation after clearing any trip or link loss. Preserves pause.",
        inputs -> plant.recover());
  }

  // Both Variables answer for the session that reads or samples them, using the same rule as
  // the Methods. The stored values supply the timestamps and answer internal reads.
  private void installSessionValues() {
    canControl
        .getFilterChain()
        .addLast(
            AttributeFilters.getValue(context -> {
              var stored = (DataValue) context.getAttribute(AttributeId.Value);
              return context
                  .getSession()
                  .map(session -> withValue(stored, Variant.ofBoolean(canControl(session))))
                  .orElse(stored);
            }));

    nextAction
        .getFilterChain()
        .addLast(
            AttributeFilters.getValue(context -> {
              // Control can change while the stored hint is read. Check it on both sides so that a
              // claim or release in progress never pairs one scene's hint with another's control.
              Optional<String> message = context.getSession().flatMap(this::controlMessage);
              var stored = (DataValue) context.getAttribute(AttributeId.Value);
              return message
                  .or(() -> context.getSession().flatMap(this::controlMessage))
                  .map(text -> withValue(stored, Variant.ofString(text)))
                  .orElse(stored);
            }));
  }

  /** The message that replaces the scene's hint while {@code session} cannot act on it. */
  private Optional<String> controlMessage(Session session) {
    Control current = control;
    if (current == null) {
      return Optional.empty();
    }
    if (hasEnded(current)) {
      return Optional.of(RESUMING_ACTION);
    }
    return current.session() == session ? Optional.empty() : Optional.of(OBSERVER_ACTION);
  }

  private static DataValue withValue(DataValue stored, Variant value) {
    return stored.copy(builder -> builder.setValue(value));
  }

  /** Whether {@code session} controls a Manual plant and can enable or disable its Conditions. */
  boolean canSetEnabled(Session session) {
    Control current = control;
    return current != null
        && current.session() == session
        && !hasEnded(current)
        && plant.mode() == SimulationMode.Manual;
  }

  private boolean canControl(Session session) {
    Control current = control;
    return current == null || current.session() == session || hasEnded(current);
  }

  // A channel reconnect keeps its Session, so it neither ends nor renews control.
  private boolean hasEnded(Control current) {
    return current.session().isClosed()
        || nanoClock.getAsLong() - current.renewedAt() >= CONTROL_LEASE.toNanos();
  }

  void execute(Session session, Command command) throws UaException {
    if (session.isClosed()) {
      throw new UaException(StatusCodes.Bad_SessionClosed);
    }
    releaseEndedControl();
    Control current = control;
    if (current != null && current.session() != session) {
      throw new UaException(StatusCodes.Bad_UserAccessDenied);
    }

    if (!command.apply()) {
      throw new UaException(StatusCodes.Bad_InvalidState);
    }

    boolean released = plant.mode() == SimulationMode.Automatic && !plant.paused();
    completeCommand(released ? null : new Control(session, nanoClock.getAsLong()));
  }

  void advance() {
    if (!releaseEndedControl() && plant.advance()) {
      publish();
    }
  }

  // Check even when paused or off, so an abandoned scene always returns to Automatic.
  private boolean releaseEndedControl() {
    Control current = control;
    if (current == null || !hasEnded(current)) {
      return false;
    }
    setMode(SimulationMode.Automatic);
    completeCommand(null);
    return true;
  }

  // Claim control before publishing the new scene and release it only afterwards. Other sessions
  // then never see a hint for a scene that they cannot operate or that is about to end.
  private void completeCommand(@Nullable Control next) {
    if (next != null) {
      setControl(next);
    }

    publish();
    if (plant.mode() != SimulationMode.Manual) {
      restoreDisabledConditions();
    }

    if (next == null) {
      setControl(null);
    }
  }

  private void setControl(@Nullable Control next) {
    Control previous = control;
    control = next;

    Session previousSession = previous != null ? previous.session() : null;
    Session nextSession = next != null ? next.session() : null;
    if (previousSession != nextSession) {
      // The readings of every other session change now. Give them a matching SourceTimestamp.
      factory.setValue(canControl, Variant.ofBoolean(next == null));
    }
  }

  private boolean setMode(SimulationMode requested) {
    if (plant.mode() != requested) {
      plant = new PlantSimulation(requested);
    } else if (requested == SimulationMode.Automatic) {
      // Selecting Automatic resumes a paused load cycle without restarting it.
      plant.setPaused(false);
    }
    return true;
  }

  // Only the manual controller can enable or disable a Condition. On exit, re-enable it through
  // Milo's own Method after evaluating the destination inputs. Never fabricate a retraction or Ack.
  private void restoreDisabledConditions() {
    for (EquipmentModel model : models) {
      for (Condition condition : model.conditions()) {
        if (!condition.isEnabled()) {
          UaMethodNode enable = condition.getNode().getEnableMethodNode();
          NodeId objectId = condition.getConditionId();
          var call = new CallMethodRequest(objectId, enable.getNodeId(), new Variant[0]);
          StatusCode status =
              enable
                  .getInvocationHandler(objectId)
                  .invoke(AccessContext.INTERNAL, call)
                  .getStatusCode();
          if (status.isBad() && !condition.isEnabled()) {
            throw new IllegalStateException("Cannot re-enable " + objectId + " (" + status + ")");
          }
        }
      }
    }
  }

  private boolean step(Variant[] inputs) throws UaException {
    if (!(inputs[0].value() instanceof UInteger seconds)) {
      throw invalidArgument(StatusCodes.Bad_TypeMismatch);
    }
    if (seconds.longValue() < 1 || seconds.longValue() > 60) {
      throw invalidArgument(StatusCodes.Bad_OutOfRange);
    }
    int advanced = 0;
    while (advanced < seconds.intValue() && plant.step()) {
      publish();
      advanced++;
    }
    return advanced > 0;
  }

  void publish() {
    Sample sample = plant.sample();
    if (sample.equals(lastPublished)) {
      return;
    }

    factory.setValue(mode, Variant.ofEnum(sample.mode()));
    factory.setValue(scenario, Variant.ofEnum(sample.scenario()));
    factory.setValue(phase, Variant.ofEnum(sample.phase()));
    factory.setValue(elapsed, Variant.ofUInt32(uint(sample.elapsed())));
    factory.setValue(paused, Variant.ofBoolean(sample.paused()));
    factory.setValue(nextAction, Variant.ofString(sample.nextAction()));

    for (EquipmentModel model : models) {
      model.publish(sample);
    }
    for (EquipmentModel model : models) {
      model.evaluate(sample);
    }
    lastPublished = sample;
  }

  // OPC UA encodes Enumeration values as Int32. A local invocation may already carry
  // the typed value. Never treat the declaration order of a Java enum as its wire code.
  private static <E extends UaEnumeratedType> E enumValue(Variant input, E[] choices)
      throws InvalidArgumentException {
    Object raw = input.value();
    for (E choice : choices) {
      if (raw == choice || raw instanceof Integer code && code == choice.getValue()) {
        return choice;
      }
    }
    throw invalidArgument(
        raw instanceof Integer || raw instanceof UaEnumeratedType
            ? StatusCodes.Bad_OutOfRange
            : StatusCodes.Bad_TypeMismatch);
  }

  private static InvalidArgumentException invalidArgument(long status) {
    return InvalidArgumentException.builder(1).reject(0, status).build();
  }

  private static boolean flag(Variant[] inputs) throws UaException {
    if (!(inputs[0].value() instanceof Boolean value)) {
      throw invalidArgument(StatusCodes.Bad_TypeMismatch);
    }
    return value;
  }

  private static Argument argument(String name, NodeId type, String description) {
    return new Argument(name, type, ValueRanks.Scalar, null, LocalizedText.english(description));
  }

  private void method(String name, String description, Method action, Argument... inputs) {
    UaMethodNode method =
        UaMethodNode.builder(factory.nodeContext())
            .setNodeId(deriveChildNodeId(id, name))
            .setBrowseName(factory.qualifiedName(name))
            .setDisplayName(LocalizedText.english(name))
            .setDescription(LocalizedText.english(description))
            .setExecutable(true)
            .setUserExecutable(true)
            .addAttributeFilter(
                new AttributeFilter() {
                  @Override
                  public @Nullable Object getAttribute(
                      AttributeFilterContext context, AttributeId attribute) {
                    if (attribute == AttributeId.UserExecutable) {
                      return context
                          .getSession()
                          .map(SimulationNodes.this::canControl)
                          .orElse(true);
                    }
                    return context.getAttribute(attribute);
                  }
                })
            .buildAndAdd();
    factory.addComponent(method, id);
    if (inputs.length > 0) {
      method.setInputArguments(inputs);
    }

    method.setInvocationHandler(
        new AbstractMethodInvocationHandler(method) {
          @Override
          public Argument[] getInputArguments() {
            return inputs;
          }

          @Override
          public Argument[] getOutputArguments() {
            return new Argument[0];
          }

          @Override
          protected Variant[] invoke(InvocationContext context, Variant[] values)
              throws UaException {
            Session session =
                context
                    .getSession()
                    .orElseThrow(() -> new UaException(StatusCodes.Bad_SessionIdInvalid));
            commands.execute(session, () -> action.invoke(values));
            return new Variant[0];
          }
        });
  }
}
