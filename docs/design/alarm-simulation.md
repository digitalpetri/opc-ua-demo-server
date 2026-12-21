# A demo plant you can operate

**Simulation guide · 21 December 2026 · Milo 1.2.0**

**Compliance Test Tool (CTT) alarm fixtures are now opt-in.** In a [local probe][probe],
CTT supplied 465 of 472 notifications in a 37-second window. Turning off only those
fixtures reduced the Server stream to seven notifications, the same seven seen
directly on Plant.

**Choose a plant profile at startup.** Use `tour` for visitors and `manual` for
repeatable tests. The current default, `exercise`, cycles all 15 Conditions for
interoperability testing. In an accelerated run it eventually retained all 15.

## Try it from a client

Set `address-space.alarms.profile` in `server.conf` to `"tour"` or `"manual"` and
restart. Subscribing directly to Plant isolates it from CTT.

1. In the unattended tour, subscribe to `Demo/Alarms/Plant` and call ConditionRefresh.
   On a fresh start P-101 is running at high load with elevated vibration.
   Read its Vibration, limits and RunningState.
   Acknowledge with a comment. The alarm stays active. Watch the load fall, vibration
   recover and the acknowledged row leave the retained set.
2. When TK-200 fills too far, let the level recover **before** acknowledging. Reconnect
   and refresh. The inactive alarm still needs acknowledgement. Acknowledge it and
   refresh again. Its row is gone.
3. On a manual instance, subscribe at PowerHouse, P-101 and B-100. At Ready write
   `P-101.ForceTrip = true`. Acknowledge the trip, wait for drum Low, then acknowledge
   drum Low. Write `P-101.ResetTrip = true`, call `Simulation.Recover()` and wait for
   feed to return. Confirm each alarm. A second client should see the same work
   disappear, one Condition at a time.

These are simulator exercises. The thresholds and compressed time do not specify how to
operate or protect real equipment.

## Configuration and migration

The plant and CTT switches are independent. The server reads and validates
`alarms.profile` at startup only when `alarms.enabled` is true. All keys below
are relative to `address-space`.

| Use | `alarms.enabled` | `alarms.profile` | `ctt.enabled` | `ctt.alarms-and-conditions.enabled` |
| --- | --- | --- | --- | --- |
| Unattended demo, planned next default | true | `tour` | true | **false** |
| Interactive lab or scripted client | true | `manual` | either | false |
| Current default, including rare types | true | `exercise` | either | false |
| Focused A&C conformance | false | ignored | true | true |
| Reproduce the old mixed stream | true | `exercise` | true | true |

The [default tick interval][defaults] is one second. Each completed step advances
one simulated second. Lower `alarms.tick-interval` to accelerate a test. CTT uses its
own clock with a 400 ms dwell. Enable optional fixtures only for targeted Confirm
and Shelving tests. The Server notifier sees every enabled source.

[Configuration loading][config-loader] copies the full defaults on first use and
merges the user's file over packaged defaults on later starts. The server leaves
existing files untouched. **The fallback changes to `tour` in the next release.**
Pin `address-space.alarms.profile = "exercise"` for scripts that rely on current
writes or timing. A full file copied by this release already pins `exercise`.

The startup log identifies both producers and the active profile. Older full files
can explicitly enable CTT alarms. When both producers run the server logs a warning.
To silence the fixtures while retaining the rest of CTT, set

```hocon
address-space.ctt.alarms-and-conditions.enabled = false
```

The [public instance][readme] allows anonymous sessions. There is no special plant
operator role. In `tour`, process controls are read-only, scenario Methods are absent
and Disable returns `Bad_UserAccessDenied`. Visitors can refresh, comment, acknowledge,
confirm and use bounded shelving where supported. These actions are shared. No visitor
can stop the cycle or leave a Condition disabled. In `manual`, all clients including
anonymous can operate the simulation. Use a dedicated instance for a lab.

## Plant and pace

TK-200 holds treated makeup water upstream of a buffered feed system. PLC-01 reports
the tank instruments. P-101 feeds B-100. Steam demand changes pump load and tank draw.
Loss of tank telemetry affects only the measurements. Loss of feed reduces drum inventory.

At the manual baseline, P-101 runs with matching command, B-100 has 50% drum level,
36 bar and 300 °C, and TK-200 holds 70% at 45 °C. Instruments are healthy and both
temperatures match their setpoints. Rate history starts from the first valid readings.

Only `exercise` adds Gaussian noise. The other profiles use a small periodic ripple
on steam pressure and temperature. The motor heats under high load and cools when
stopped. Winding temperature changes by at most 0.04 °C per step, including on restart
(2.4 °C/min versus the 5 °C/min limit). Ordinary tank draw stays above the falling rate
threshold of −1.8 percentage points/s.

| Source | Tour activations | Additional manual activations | Activated only by exercise |
| --- | --- | --- | --- |
| P-101 | Vibration | Overload trip | Bearing temperature, winding temperature rate, command mismatch |
| B-100 | None | Drum level | Steam pressure, outlet temperature deviation, pilot flame |
| TK-200 | Level | Level transmitter fault | Level rate, temperature deviation |
| PLC-01 | None | Communication loss | CPU diagnostic |

All 15 remain browsable, and `exercise` drives all 15. The tradeoff is narrower live
type coverage on a shared tour. Use the isolated exercise profile for a client that
needs to see every type. A change in Quality alone does not activate a limit alarm.

### Unattended tour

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

Set `address-space.alarms.profile = "manual"` with CTT alarms off. From Ready use
`Start` with the exact names below. The four fault scenarios hold their end states
until intervention. Starting `Tour` on this instance runs the same trace with manual
controls available. All scenes use the same measurements and alarm logic.

| Scenario | Cause, progression and stable result | Operator experiment |
| --- | --- | --- |
| `Vibration` | Ramp load from normal to the tour peak in 15 s. Hold at 5.2 mm/s. | TimedShelve for 15,000 ms and wait. Try OneShotShelve, then Recover to unload. |
| `TankFill` | Makeup valve sticks. From 70% add 0.5 points/s to 85% at 30 s, then ⅓ point/s to 95% at 60 s. Independent isolation stops filling at 97% at 66 s. | Recover at High to prevent HighHigh, or wait and observe both non-exclusive bits. Drain at 0.5 points/s to 70%. |
| `FeedLoss` | Electrical overload trips P-101 immediately. Feedback and run demand drop together. Vibration coasts down from its actual value. Drum inventory falls from 50% by one point/s. Low at 30 s triggers a simulated steam load cut and firing runback. Remaining draw stops at 18%. | Acknowledge the trip. Write ResetTrip. Verify the pump stays stopped. Recover restarts it, restores feed and refills the drum. |
| `SensorFault` | Fail the level transmitter. Hold the instrument diagnostic and invalidate level and rate only. | Interrupt and restore PLC I/O while the sensor remains failed. Verify temperature recovers independently. Recover repairs the sensor. |
| `Tour` | Resume the unattended demonstration at its first sample. | Recover returns to manual control. |

For a stable multi-source display, begin with a fresh manual instance.

1. Start TankFill and acknowledge at HighHigh. At 97% write
   `PLC-01.ForceCommsLoss = true`. Refresh on TankFarm. Expect the active,
   acknowledged level alarm with bad quality alongside the active, unacknowledged
   PLC alarm with Good quality. Each equipment notifier returns just its own row.
2. Clear the force. The PLC alarm becomes inactive and remains unacknowledged.
   The level alarm stays active and acknowledged with Good quality. Leave these
   two rows in place for as long as the client needs.
3. Recover and observe the renewed acknowledgement below. Acknowledge both after
   they become inactive. Refresh should now return just the start and end markers.

The tank alarm retains its existing High/HighHigh severities 500/900, the vibration
warning 500, overload 800, drum Low 500, transmitter fault 800 and PLC loss 900.
Returning to normal restores the base Severity. Vibration High has a 0.3 mm/s
deadband. Tank High, HighHigh and drum Low have two points each. In TankFill
recovery from 97%, HighHigh clears below 93% at +9 s, High clears below 83% at +29 s,
and Ready returns at +54 s. Milo [requires acknowledgement again][falling] on the
retreat to High. These crossings use exact, noise-free samples.

In `tour` and `manual`, inspect `P-101.Load` and `TK-200.MakeupValvePosition` (both
percent) and `B-100.FeedAvailable` (Boolean). Each Condition's Description suggests
an operator response. Milo writes short transition Messages such as `Active/High`
and `Acknowledged`.

## Shared controls

In `tour` and `manual`, browse to the `Simulation` Object (EventNotifier 0) under
`Demo/Alarms`, alongside Plant. The following Variables are read-only.

| Variable | Type | Meaning |
| --- | --- | --- |
| Scenario | String | One of the five names, or `None` at baseline |
| Phase | String | `Ready`, `Running`, `Holding`, `Offline`, `Recovering` |
| ElapsedSeconds | UInt32 | Time since Start in simulated seconds. The running tour shows position 0–179. Ready shows 0. |
| Paused | Boolean | Independent of phase. Always false in the unattended profile. |
| NextAction | String | A short prompt, e.g. “Write P-101.ResetTrip, then call Recover to restore feed.” The tour describes the next change. |
| AvailableScenarios | String[] | Manual only. Rank 1, listing the exact Start arguments. |

In both profiles, the two temperature setpoints, CommandedState and equipment
SimulationEnabled become read-only. They reflect fixed targets, controller output and
the shared run state. Both AccessLevel and UserAccessLevel advertise read-only access.
Select `exercise` for scripts that need these writes.

The following controls are available in manual only.

* `Start(String name)` requires unpaused Ready. It resets elapsed time and evaluates
  sample 0 before returning Good, so an immediate refresh sees a forced trip. Ramps
  and Tour enter Running. Stable faults enter Holding. Unknown names return `Bad_InvalidArgument`.
* `SetPaused(Boolean)` freezes or resumes process sampling and time. Condition methods,
  refresh and shelving timers keep working. Process writes fail while paused.
* A true `ForceTrip` write is equivalent to `Start("FeedLoss")`. A true `ResetTrip`
  requires a present trip. It releases the latch independently of the drum trajectory.
  Both inputs read back false. Writing false is a no-op.
* `ForceCommsLoss` is maintained. Set true at Ready or while holding TankFill or
  SensorFault to enter Offline. Clearing it starts I/O recovery, preserving the
  underlying scene. Unchanged writes are no-ops. After restoring the link, return
  directly to Holding for SensorFault. Otherwise stay Recovering for two valid
  samples, then return to Holding for TankFill or Ready at baseline. The write
  supplies the first sample and the next advancing tick supplies the second.
* `Recover()` requires the link restored and the trip reset. It releases pause and
  starts Recovering. Calling again resumes an interrupted recovery without restarting
  the ramp. At Ready it just releases pause. Pump unloading takes 15 seconds.
  During restart the controller cuts demand and inhibits expected mismatch for
  10 seconds while waiting for running feedback. Drum level then rises by one
  point/s, clearing Low above 22%. Sensor repair supplies the first valid sample
  immediately and waits one tick for the second. The plant returns to Ready with
  Good quality within 60 advancing ticks. Finish restoring communications before
  calling Recover.

Disallowed sequences return `Bad_InvalidState` without changing state. No-ops return
Good when unpaused. Commands and ticks share a lock. Only the first conflicting start succeeds. Disconnect leaves the plant available to another client. Recovery never
acknowledges, confirms, clears comments, disables or explicitly unshelves Conditions.
Normal state changes still apply, including one-shot unshelving.

Repeatability covers the same process inputs, phases and limit crossings from Ready.
Operator state persists within the run. Finish outstanding work, unshelve and re-enable
before comparing full event traces, or start an isolated fresh manual instance. A server
restart starts a new simulated plant. Durable restoration across a real plant restart
is outside this simulation ([Part 9 §4.12][restart]).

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

Resolve `urn:opc:eclipse:milo:opc-ua-demo-server:namespace:demo` at runtime. All profiles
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
in manual and is separate from OPC UA LatchedState/Reset. In manual, Disable
retracts a retained alarm and suppresses further events until Enable. Evaluation
continues during disabling and shelving. Enable reflects the current situation.
Shelving flags events with SuppressedOrShelved. One-shot releases on
deactivation and both shelving options honor the 30-minute maximum on vibration and
tank temperature in real time. At a 20 ms tick a 15 s TimedShelve can span 750 simulated
seconds. Test expiry on a held alarm. See [ConditionType][condition], [Acknowledge][ack],
[Confirm][confirm] and [AlarmConditionType][alarm].

### Branches and refresh

The pinned SDK's `ConditionBranch` and `Condition.createRefreshSnapshots`
support only the current (null BranchId) state. A new activation or active limit change
can supersede the prior acknowledgement obligation. The SDK tracks 32 recent EventIds
and validates the obligation each belongs to. A comment can change EventId without
starting a new obligation. An earlier cycle cannot acknowledge a later one. Demonstrate
the [current-only model][current-only]. Reproduce it in manual with two trips separated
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
[SystemOffNormal][system] alarm stays Good even as the link fails. In the new driver,
distinguish the unavailable input from the status value reported in each alarm's
Quality field ([§5.14.2][comms] and [§5.5.2][condition]).

| State | TK-200 measurements | Quality of TK-200 Conditions |
| --- | --- | --- |
| Link down | Level, temperature, makeup valve feedback and transmitter health null with `Bad_CommunicationError` | All four `Bad_NoCommunication` |
| Link up, transmitter failed | Level null with `Bad_SensorFailure`. Valid fault indication and temperature. | Level and rate `Bad_SensorFailure`. Diagnostic active and Good. Temperature Good. |
| First valid sample after a gap | Fresh Good inputs | Rate `Bad_WaitingForInitialData`, others Good |
| Second consecutive valid sample | Compute the rate from these two samples | All Good |

Treat the alarms as locally evaluated. While an input is unavailable hold the last
alarm state. Avoid a false clear, invented sensor fault or rate spike. A quality
change alone generates an event only for a retained Condition. Publish fresh data
before restoring quality. Quality and limit changes can generate separate events.
The existing exercise driver keeps `Bad_CommunicationError` for both input and Quality.

## Implementation and verification

[AlarmNodesFragment][fragment] registers the same Conditions in each profile. The
exercise driver runs the independent equipment cycles. The [shared simulation][model]
computes an immutable sample for all four machines. [SimulationNodes][bindings]
publishes the inputs before evaluating Conditions. The first sample is evaluated
after registration. Manual Methods and validated writes run under the same lock as
scheduled ticks. A late command returns `Bad_Shutdown`. Pulse inputs never store true.
Milo invokes Condition interceptors under its own lock, so they never enter the plant
lock. Shutdown cancels dispatch, drains in-flight work and unregisters Conditions.

The [simulation tests][model-tests] advance time directly. The [client tests][client-tests]
exercise the network contract alongside the [original exercise tests][tests].
General fault composition, event history and durable recovery are outside the
simulator's scope.

Repeating the [probe][probe] over seconds 80 through 117 with this release's defaults
gave seven live Server notifications and six retained identities. Mixed exercise gave
472 notifications and eleven retained identities. The plant contributed the same seven
events in both runs. The other 465 came from CTT.

### Verification

* With a deterministic clock run ten tour cycles. Require the specified crossings,
  bounded values, four changes per cycle and at most two retained identities without
  input. Run ten simulated minutes at Ready and five minutes at each plateau with
  no spontaneous transitions. Check both sides of deadbands and early recovery.
  Verify that startup, trips and reconnects produce no false spikes and that changing
  the wall-clock tick rate preserves the simulation trace.
* With a UA client capture live events and refresh on Server, Plant, both areas and
  individual machines. Check IDs, classes, InputNode, quality, severity and state bits.
  Exercise the table above, duplicate and unknown EventIds, stale-cycle acknowledgement,
  shelving expiry while paused (short real timer), Disable/Enable, partial recovery and
  two competing clients. Use the [observed sequence][falling] for LastSeverity.
  Verify tour rejects process writes and Disable. Verify no stray event after shutdown.
  Avoid exact publication times or order across items.
* Repeat the [probe windows][probe] on fresh defaults and mixed exercise. Compare live
  events by origin, retained keys and idle intervals. Confirm that Server now sees zero
  CTT alarm traffic by default. Keep CTT base and optional fixture tests separate.
* Follow [running-tests.md][running] to set up the toolchain and run the unit tests.
  Run the focused alarm integration tests with
  `mise exec -- mvn -q verify -Dit.test=PlantSimulationIT,AlarmNodesIT,AlarmsAndConditionsIT`
  and the full suite with `mise exec -- mvn -q clean verify`. CTT certification is separate.

[fragment]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/AlarmNodesFragment.java
[model]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlantSimulation.java
[bindings]: ../../src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/SimulationNodes.java
[model-tests]: ../../src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlantSimulationTest.java
[client-tests]: ../../src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlantSimulationIT.java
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
