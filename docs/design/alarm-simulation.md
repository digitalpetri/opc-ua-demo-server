# A demo plant you can operate

**Simulation guide · 21 December 2026 · Milo 1.2.0**

**One plant, one set of 15 Conditions, one control point.** Subscribe to events on
`Demo/Alarms/Plant`. Browse to its sibling `Demo/Alarms/Simulation` to control the
plant. The server starts in Automatic mode. Clients can pause the clock, replay a
fault or park the equipment without restarting the server or replacing monitored
items.

## Try it from a client

The calls below use symbolic enum names. If the client asks for raw values, use
`Int32` codes. Manual is 1, FeedLoss is 3 and Automatic is 2.

1. Subscribe to Plant and call `ConditionRefresh` on ConditionType. At startup P-101
   runs at high load with elevated vibration. Acknowledge the alarm with a comment.
   The alarm stays active. Watch it leave the retained list when vibration falls.
2. Call `SetMode(Manual)`, then `SetPaused(true)`. Call `Start(FeedLoss)` and acknowledge
   the pump trip. Call `Step(30)` to see drum Low on the boiler. Subscribe to
   PowerHouse to follow both machines or to P-101 to isolate the trip.
3. Call `ResetTrip()`. The motor stays stopped and the trip still needs confirmation.
   Call `Recover()` and `Step(60)` to restart the pump and refill the drum. Confirm the
   trip, then acknowledge and confirm the drum alarm. Refresh to check the result.
4. Call `SetMode(Automatic)` to return control to other visitors.

The thresholds and compressed time are illustrative. They describe this simulator only.

## Runtime controls

`Simulation` has EventNotifier 0. The Variables are read-only. The Methods share
their argument types with the Variables that report the selected mode and scenario.

| Variable | DataType | Values |
| --- | --- | --- |
| `Mode` | `SimulationMode` | Off (0), Manual (1), Automatic (2) |
| `Scenario` | `SimulationScenario` | None (0) or an [operator exercise](#operator-exercises) (1–11) |
| `Phase` | `SimulationPhase` | Stopped (0), Ready (1), Running (2), Holding (3), Offline (4), Recovering (5) |
| `AvailableModes` | `SimulationMode[]` | All three modes |
| `AvailableScenarios` | `SimulationScenario[]` | All incidents accepted by Start. Excludes None. |
| `ElapsedSeconds` | `UInt32` | Process clock in simulated seconds |
| `Paused` | `Boolean` | Whether the clock is paused |
| `NextAction` | `String` | A hint about the next change or command. Tells an observer that another session has control. |
| `CanControl` | `Boolean` | Whether the reading session can call the Simulation Methods |

`CanControl` and `NextAction` depend on the session that reads or monitors them. Two clients
can see different values at the same time.

Follow the Variable's DataType or the Method's InputArguments to the same concrete
subtype of Enumeration, for example `Demo.Types.SimulationMode` in the demo namespace.
Use the [DataTypeDefinition][enum-metadata] attribute to read an EnumDefinition with
explicit numeric values, names and display labels. The zero-based codes also index the
localized EnumStrings property. Clients send [Int32 values][enum-wire] in the Call
request. A label is for display only. Each enum has its own codes, so use the
declared argument type to interpret a number.

| Mode | On entry | What stays steady |
| --- | --- | --- |
| `Automatic` | Run the three-minute load cycle from sample 0. | Four inspection windows of 45 seconds each. |
| `Manual` | Set normal inputs and wait at Ready. | Faults hold until recovery. The operator can pause mid-ramp. |
| `Off` | Immediately park the simulated inputs at normal values and enter Stopped. | No new process transitions. All nodes and outstanding operator work remain available. |

| Method | When to call it | Effect |
| --- | --- | --- |
| `SetMode(SimulationMode mode)` | When the session has control or the plant is unclaimed. | A different mode resets the process and clears pause. Selecting the current mode preserves the sample. Selecting Automatic also resumes a paused load cycle. |
| `SetPaused(Boolean paused)` | Automatic or Manual | Pause or resume the clock at the current sample. Commands and Condition actions remain available. |
| `Step(UInt32 seconds)` | Paused during the load cycle, a scenario or link recovery | Evaluate every simulated second, from 1 to 60 per call. Stop early at Ready and remain paused. |
| `Start(SimulationScenario scenario)` | Manual, Ready and link online | Start one incident immediately, including while paused. |
| `ResetTrip()` | P-101 overload latched | Clear the equipment trip. Feed remains interrupted. |
| `SetCommsLoss(Boolean lost)` | Manual at Ready or holding TankFill or SensorFault | Interrupt or restore PLC-01 remote I/O. Restore the link before recovery. |
| `Recover()` | Manual with the link restored and trip reset | Begin recovery from the present sample. A second call leaves the ramp and pause state intact. |

`Scenario` is None outside a manual incident. The manual clock starts at zero,
advances through Running, Holding and Recovering, and resets at Ready. Offline
overlays the underlying phase while measurements are lost. In Automatic mode
the clock wraps at 180 seconds. The scheduler requests one tick each second and
skips a busy tick. Step uses the same process model. A large step can deliver
several events in one publish interval. Read the event fields to see intermediate
transitions. A sampled Variable subscription can report just the last value.

An invalid input returns `Bad_InvalidArgument`. Inspect the [argument results][call]
for the reason. A String argument to SetMode or Start yields `Bad_TypeMismatch`.
An undefined code, `Start(None)` or a step outside 1–60 yields
`Bad_OutOfRange`. A valid command in the wrong state returns `Bad_InvalidState`.
Commands never queue a fault for later.

### Who controls the plant

On the [public server][readme], any session can take control of the shared plant,
including an anonymous session. Selecting Manual, selecting Off or pausing the
automatic cycle takes control. Control ends when the session resumes Automatic
mode, closes, expires or goes 15 minutes without a successful Simulation command.

Other sessions read `CanControl` as false and see UserExecutable false on Simulation
Methods. Their calls return `Bad_UserAccessDenied`. They can still subscribe, refresh,
comment, acknowledge, confirm and shelve where supported. All see the same operator
actions. Monitor `CanControl` to learn when the plant is free.

Each successful Simulation command restarts the 15-minute timer. To extend a Manual
or Off session without changing the scene, repeat `SetMode` with the current mode.
To keep an automatic cycle paused, repeat `SetPaused(true)`. Calling
`SetMode(Automatic)` resumes the cycle and releases control. Rejected commands,
reads, subscriptions and Condition actions do not renew control. The timer uses
real time and continues while the plant is paused or Off.

A channel reconnect that preserves the Session keeps control without renewing it.
A client that disconnects cleanly gives up control at once. After a crash or network
loss the Session lasts until its timeout, which this server limits to five minutes.

On the first tick or command after control ends, a paused automatic cycle resumes in
place. If the plant was in Manual or Off, it starts a new cycle in Automatic mode.
`NextAction` reports the pending return to Automatic during this brief interval.
Use a dedicated server for a lab that needs isolation.

Only the controlling session in Manual can Enable or Disable a Condition. Leaving Manual
automatically re-enables disabled Conditions using the destination inputs. Changing
mode can cause real transitions, including a return to normal or a new activation.
It never issues an acknowledgement or confirmation. To inspect an incident exactly
as it stands, **pause**. To leave healthy inputs with no ongoing scenarios, use
**Off**. A server restart creates a fresh simulation with no durable operator state
([Part 9 §4.12][restart]).

## Configuration and migration

The [defaults][defaults] install the plant and leave Compliance Test Tool (CTT)
alarm fixtures off. `address-space.alarms.enabled` controls whether the subtree
exists. The server ignores old `address-space.alarms.profile` and
`address-space.alarms.tick-interval` values. The independent equipment cycles
have been removed. The [configuration loader][config-loader] preserves existing
files. A file that explicitly enables both producers will still do so and startup
will log a warning.

| Goal | `address-space.alarms.enabled` | `address-space.ctt.enabled` | `address-space.ctt.alarms-and-conditions.enabled` |
| --- | --- | --- | --- |
| Demo with other CTT nodes (default) | true | true | false |
| Focused A&C conformance | false | true | true |
| Intentional mixed traffic at Server | true | true | true |

CTT runs on its own clock with a default dwell of 400 ms. Pausing or parking the
plant leaves CTT untouched. Use Plant for a scoped subscription when both run.

| Earlier client operation | Current operation |
| --- | --- |
| Set a profile and restart | Call `SetMode`. |
| Change tick interval or write a machine's SimulationEnabled | Pause the common clock and use `Step`. |
| Write P-101.ForceTrip or ResetTrip | Start `FeedLoss`, then call `ResetTrip()` and `Recover()`. |
| Write PLC-01.ForceCommsLoss | Call `SetCommsLoss`. |
| Write CommandedState or temperature setpoints | These now reflect the model. Use `PumpStall`, `LoadRejection` or `HeaterFault` to observe mismatches and deviations. |

## Plant and pace

TK-200 holds treated makeup water upstream of a buffered feed system. PLC-01 reports
the tank instruments. P-101 feeds B-100. Steam demand changes pump load and tank draw.
Loss of tank telemetry affects only the measurements. Loss of feed reduces drum inventory.
During Vibration, FeedLoss and PumpStall, the makeup valve follows pump load to
hold the tank level at 70%.

At the manual baseline, P-101 runs with matching command, B-100 has 50% drum level,
36 bar and 300 °C, and TK-200 holds 70% at 45 °C. Instruments are healthy and both
temperatures match their setpoints. Rate history starts from the first valid readings.

A small periodic ripple moves steam pressure and temperature. The motor heats
under high load and cools when stopped. Normal winding temperature changes by
at most 0.04 °C per step, including on restart (2.4 °C/min versus the 5 °C/min
limit). Ordinary tank draw stays above the falling rate threshold of −1.8 percentage
points/s. Faults are deterministic so an operator can repeat the same intervention.

### Automatic load cycle

One load cycle takes 180 simulated seconds. Milo evaluates the limits as the inputs change.

| Simulated second | What changes | Active after transition |
| --- | --- | --- |
| 0 | Peak flow drives P-101 outside its preferred operating range. Vibration enters High at 4.5 mm/s and rises to 5.2. Reduce demand. | Vibration |
| 45 | A simulated operator has reduced demand. Vibration falls below 4.2. Tank draw falls faster than the makeup valve closes. | Neither |
| 90 | Excess inlet flow takes TK-200 through 85% toward 88%. Isolate makeup. | Level |
| 135 | The simulated operator has isolated makeup. Draw takes level below 83%. | Neither |
| 180 | Level back near 70%, peak demand returns. Repeat from 0. | Vibration |

The server evaluates sample 0 after registration. Scheduled ticks start at 1.
Without client actions, each 180-tick cycle produces four process notifications,
45 ticks apart. After tick 90 both rows remain **unacknowledged and retained**, even
when neither is active. No unattended HighHigh, trips, heartbeats or synthetic operator
acknowledgements. Acknowledging both can leave an empty list during recovery.

At the default speed a visitor may wait 45 seconds for the next change. Both High
alarms have Severity 500, so a client breaking ties by activity can still reorder two
rows. Read `Simulation.Phase` and `Simulation.NextAction` for the current state and
next expected change.

[HSE guidance][hse] favors actionable alarms with enough response time. [ISA's practical
examples][isa] and [Part 9 §5.8.18][limits] motivate deadband and delay. The timing
targets compress a recurring problem for demonstration.

### Operator exercises

Select Manual and call `Start` with one of these enum values. The 11 scenarios plus
`SetCommsLoss` exercise all 15 Conditions. Each fault holds its final process state.
Rate alarms can clear as the measurements stabilize. Recover early to intervene on
a ramp, or wait for Holding. Commands are valid while paused.

| Scenario (code) | Cause, progression and stable result | Operator experiment |
| --- | --- | --- |
| `Vibration` (1) | Ramp pump load from 50% to 100% in 15 s. Hold at 5.2 mm/s. | TimedShelve for 15,000 ms and wait. Try OneShotShelve, then Recover to unload. |
| `TankFill` (2) | Makeup valve sticks. From 70% add 0.5 points/s to 85% at 30 s, then ⅓ point/s to 95% at 60 s. Independent isolation stops filling at 97% at 66 s. | Recover at High to prevent HighHigh, or wait and observe both non-exclusive bits. Drain at 0.5 points/s to 70%. |
| `FeedLoss` (3) | Electrical overload trips P-101 immediately. Feedback and run demand drop together. Vibration coasts down from its actual value. Drum inventory falls from 50% by one point/s. Low at 30 s triggers a simulated steam load cut and firing runback. Remaining draw stops at 18%. | Acknowledge the trip. Call ResetTrip. Verify the pump stays stopped. Recover starts a 10 s delay before feed returns. The drum keeps falling toward 18% during the delay, then refills at one point/s. An early Recover can still reach Low. |
| `SensorFault` (4) | Fail the level transmitter. Hold the instrument diagnostic and invalidate level and rate only. | Interrupt and restore PLC I/O while the sensor remains failed. Verify temperature recovers independently. Recover repairs the sensor. |
| `CoolingLoss` (5) | Winding temperature rises 7.2 °C/min for 30 s. Bearing temperature reaches 85 °C. | At 31 s compare the cleared rate alarm with the active bearing alarm. |
| `PumpStall` (6) | P-101 loses running feedback while commanded on. Drum level falls as in FeedLoss. | Compare the mismatch with a latched overload. Recover directly, without ResetTrip. |
| `LoadRejection` (7) | Lost demand raises steam pressure to 46 bar and outlet temperature to 320 °C over 30 s. | Compare exclusive High and HighHigh with the separate temperature deviation. |
| `FlameLoss` (8) | Pilot flame feedback drops immediately. | Compare the OffNormal input with its NormalState. |
| `TankLeak` (9) | Level falls two points/s for 15 s before isolation at 40%. | Check rate Low at 1 s and its return at 16 s. Recover refills the tank. |
| `HeaterFault` (10) | Temperature rises from 45 to 53 °C over 30 s. | Compare the measurement with the fixed setpoint. Shelve the deviation. |
| `CpuFault` (11) | PLC-01 reports a CPU diagnostic while the I/O link remains healthy. | Contrast a system diagnostic with a communication failure. |

For a stable display of an incident spanning two machines, subscribe to TankFarm.

1. Start TankFill. Acknowledge at HighHigh. At 97% call `SetCommsLoss(true)`.
   Refresh to see the active, acknowledged level alarm with bad quality alongside
   the active, unacknowledged PLC alarm with Good quality. Each equipment notifier
   returns its own row.
2. Call `SetCommsLoss(false)`. The PLC alarm becomes inactive and remains
   unacknowledged. The level alarm stays active and acknowledged with Good quality.
   Advance one second for the second valid sample.
3. Recover and watch the renewed acknowledgement below. Acknowledge both after
   they become inactive. A TankFarm refresh now returns just the start and end
   markers if no other work was outstanding.

The tank alarm retains its existing High/HighHigh severities 500/900, the vibration
warning 500, overload 800, drum Low 500, transmitter fault 800 and PLC loss 900.
Returning to normal restores the base Severity. Vibration High has a 0.3 mm/s
deadband. Tank High, HighHigh and drum Low have two points each. In TankFill
recovery from 97%, HighHigh clears below 93% at +9 s, High clears below 83% at +29 s,
and Ready returns at +54 s. Milo [requires acknowledgement again][falling] on the
retreat to High. These crossings use exact, noise-free samples.

Inspect `P-101.Load` and `TK-200.MakeupValvePosition` (both percent) and
`B-100.FeedAvailable` (Boolean). Each Condition's Description suggests
an operator response. Milo writes short transition Messages such as `Active/High`
and `Acknowledged`.

## OPC UA contract

### Source, scope and identity

Follow `HasNotifier` from Server through Plant to PowerHouse (B-100, P-101) and
TankFarm (TK-200, PLC-01). All seven plant notifiers support SubscribeToEvents.
The server wires parents before constructing Conditions so Milo avoids adding direct
Server shortcuts. Each machine references its Conditions via `HasCondition` and
`HasComponent`. Equipment supplies SourceNode and its tag supplies SourceName.
InputNode identifies the actual Variable. Both tank level alarms use TK-200.Level
and have distinct ConditionIds. The classes are Process, Maintenance and System.
See [Part 3 §7.18][notifier] and [Part 9 §6][sources].

Resolve `urn:opc:eclipse:milo:opc-ua-demo-server:namespace:demo` at runtime. All modes
use stable identifiers such as `Demo.Alarms.Plant.PowerHouse.P-101.OverloadTripAlarm`. Select
ConditionId as the NodeId attribute on ConditionType with empty BrowsePath. A client
tracks (ConditionId, BranchId) per server. EventId identifies a notification for a
method call. Grouping by source or subscribing at an area does not change that identity.

### What stays on screen

Milo 1.2.0 computes retention here as enabled AND (active OR unacknowledged OR required
confirmation outstanding). For [AddComment][comment], Acknowledge and Confirm call
the ConditionId with the latest eligible EventId and a LocalizedText. Read the new
notification before proceeding. The trip sequence assumes a fresh instance.

| Trip notification | Active | Acked | Confirmed | Retain |
| --- | --- | --- | --- | --- |
| Overload | true | false | true | true |
| AddComment | true | false | true | true |
| Acknowledge | true | true | false | true |
| Equipment reset | false | true | false | true |
| Confirm | false | true | true | false |

Only overload and drum level have Confirm. Confirm while still active leaves the alarm
retained. Returning to normal before acknowledgement leaves work open. The
[TripAlarm][trip] describes an equipment fault. The equipment latch has no timeout
in Manual and is separate from OPC UA LatchedState/Reset. Disable
retracts a retained alarm and suppresses further events until Enable. Evaluation
continues during disabling and shelving. Enable reflects the current situation.
Shelving flags events with SuppressedOrShelved. One-shot releases on
deactivation and both shelving options honor the 30-minute maximum on vibration and
tank temperature in real time. Test expiry on a held alarm. See [ConditionType][condition],
[Acknowledge][ack], [Confirm][confirm] and [AlarmConditionType][alarm].

### Branches and refresh

The pinned SDK's `ConditionBranch` and `Condition.createRefreshSnapshots`
support only the current (null BranchId) state. A new activation or active limit change
can supersede the prior acknowledgement obligation. The SDK tracks 32 recent EventIds
and validates the obligation each belongs to. A comment can change EventId without
starting a new obligation. An earlier cycle cannot acknowledge a later one. Demonstrate
the [current-only model][current-only]. Reproduce it in Manual with two trips separated
by ResetTrip and Recover. While both EventIds are still in the window, acknowledging
the first returns `Bad_ConditionBranchAlreadyAcked`. Unknown or evicted EventIds
return `Bad_EventIdUnknown`. Neither changes the second trip. These exact results
describe this Milo version.

Test Confirm separately. If a client acknowledged the first trip but left confirmation
open, a second trip does **not** start a second confirmation while Confirmed is false.
Milo [accepted the first post-acknowledgement EventId][open-confirm] after the second
acknowledgement. Use the latest eligible ID in the walkthrough. Treat this as SDK
behavior to characterize on upgrades, without assuming independent confirmation per trip.

If preserving earlier obligations is required, add true branch support in Milo first
([Part 9 §5.7.2][branches]). Then add one opt-in two-occurrence test. For the same
ConditionId expose the previous unresolved state with a distinct non-null BranchId and
the new current state with null BranchId. Replay both, act on each by its own EventId,
and require the previous branch's final Retain=false. Keep current Retain true while
any branch needs attention. Never fabricate previous states with extra alarm nodes.

Call [ConditionRefresh][refresh] on ConditionType with SubscriptionId or
[ConditionRefresh2][refresh2] with SubscriptionId and MonitoredItemId. Expect markers
and in-scope, filter-matching retained states with the original EventIds and Times.
A live event can precede an older replay from the same Condition. Ignore duplicate
EventIds and older Times for the same key inside that refresh, including after a live
Retain=false. Keep the retraction time until RefreshEnd. If distinct IDs share a
timestamp, avoid inferring order from their bytes. Resolve ambiguity with a second
refresh once stable. A refresh does not replay the process timeline.

In a two-client check, we repaired the transmitter and restored communication, leaving
two inactive, unacknowledged alarms. A temporary test hook paused refresh after Milo
had copied the first alarm. A second client acknowledged that alarm before replay.
The first client received a live PLC retraction followed by its older retained snapshot.
Keeping the newer Time left only the transmitter alarm. A second refresh agreed.

### Data quality

Compare CommunicationHealthy with HealthyNormalState. The local
[SystemOffNormal][system] alarm stays Good even as the link fails. Distinguish the
unavailable input from the status value reported in each alarm's Quality field
([§5.14.2][comms] and [§5.5.2][condition]).

| State | TK-200 measurements | Quality of TK-200 Conditions |
| --- | --- | --- |
| Link down | Level, temperature, makeup valve feedback and transmitter health null with `Bad_CommunicationError` | All four `Bad_NoCommunication` |
| Link up, transmitter failed | Level null with `Bad_SensorFailure`. Valid fault indication and temperature. | Level and rate `Bad_SensorFailure`. Diagnostic active and Good. Temperature Good. |
| First valid sample after a gap | Fresh Good inputs | Rate `Bad_WaitingForInitialData`, others Good |
| Second consecutive valid sample | Compute the rate from these two samples | All Good |

Treat the alarms as locally evaluated. While an input is unavailable hold the last
alarm state. Avoid a false clear, invented sensor fault or rate spike. A quality
change alone generates an event only for a retained Condition. Publish fresh data and
evaluate it before restoring quality. Quality and limit changes can generate separate
events. If the alarm clears as communication returns, the Inactive event still carries
the bad quality. A Good event follows if the Condition is still retained. No event
reports the old excursion as Good.

## Implementation and verification

[DemoTypesFragment][types] registers the simulation types only when the plant is
enabled. Clients can discover them even when the other demo fragments are off.
The server builds the EnumDefinition and EnumStrings from the same explicitly
numbered Java enum constants. Keep these codes stable when adding new values.

[AlarmNodesFragment][fragment] registers the Conditions once. The [simulation][model]
computes a common sample. [SimulationNodes][bindings] publishes all process inputs
before evaluating alarms. Scheduled ticks, Methods and shutdown share one lock.
Condition interceptors consult the controller without taking that lock. Shutdown
drains in-flight work and unregisters Conditions. Late calls return `Bad_Shutdown`.

The [model tests][model-tests] follow ten cycles across the deadbands, hold each
scenario for five minutes and check early intervention. The [UA tests][client-tests]
drive Methods from clients, including 40 transitions over ten stepped load cycles. They
cover session handoff, lease expiry with a simulated clock, scoped refresh, operator
actions, bad quality and real shelving timers. The [lifecycle tests][lifecycle-tests]
exercise channel replacement, Session timeout and shutdown during Step. The
[plant tests][tests] check the notifier tree and which Conditions activate in each scenario.

In a repeat of the [local probe][probe] with the packaged alarm defaults, Server and
Plant each reported **one live notification** from seconds 80 through 117. Tank
level reached High. The retained list gained a second row and never reordered with
unchanged membership. At 118 s both refreshes contained the inactive vibration
alarm and active level alarm. The original mixed stream had 472 live notifications
in that window, including 465 from CTT. These are local server observations. The
client chooses how to order its rows.

Follow [running-tests.md][running] for toolchain setup. Run the alarm integration
tests with `mise exec -- mvn -q verify -Dit.test=PlantSimulationIT,SimulationLifecycleIT,AlarmNodesIT,AlarmsAndConditionsIT`
and the full suite with `mise exec -- mvn -q clean verify`. CTT certification is separate.

[enum-metadata]: https://reference.opcfoundation.org/specs/OPC-10000-3/5.8.3
[enum-wire]: https://reference.opcfoundation.org/specs/OPC-10000-3/5.8.2
[call]: https://reference.opcfoundation.org/specs/OPC-10000-4/5.12.2
[types]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/types/DemoTypesFragment.java
[fragment]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/AlarmNodesFragment.java
[model]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlantSimulation.java
[bindings]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/SimulationNodes.java
[model-tests]: ../../src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlantSimulationTest.java
[client-tests]: ../../src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlantSimulationIT.java
[lifecycle-tests]: ../../src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/SimulationLifecycleIT.java
[probe]: ../research/2026-12-21-alarm-simulation.md
[falling]: ../research/2026-12-21-alarm-simulation.md#why-a-falling-level-can-require-a-second-acknowledgement
[open-confirm]: ../research/2026-12-21-alarm-simulation.md#an-open-confirmation-can-span-two-trips
[readme]: ../../README.md
[config-loader]: ../../src/main/java/com/digitalpetri/opcua/server/OpcUaDemoServer.java
[defaults]: ../../src/main/resources/default-server.conf
[tests]: ../../src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/AlarmNodesIT.java
[running]: ../running-tests.md
[hse]: https://www.hse.gov.uk/Humanfactors/topics/alarm-management.htm
[isa]: https://www.isa.org/web/acom/article/solve-common-problems-industrial-automation-alarm-systems
[notifier]: https://reference.opcfoundation.org/specs/OPC-10000-3/7.18
[sources]: https://reference.opcfoundation.org/specs/OPC-10000-9/6
[limits]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.8.18
[condition]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.5.2
[alarm]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.8.2
[comment]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.5.6
[trip]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.8.24.4
[system]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.8.24.3
[ack]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.7.3
[confirm]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.7.4
[branches]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.7.2
[current-only]: https://reference.opcfoundation.org/specs/OPC-10000-9/b-1-2
[refresh]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.5.7
[refresh2]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.5.8
[comms]: https://reference.opcfoundation.org/specs/OPC-10000-9/5.14
[restart]: https://reference.opcfoundation.org/specs/OPC-10000-9/4.12
