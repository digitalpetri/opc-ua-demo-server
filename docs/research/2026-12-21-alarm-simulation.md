# What a client sees on the demo server

Measured on `06d903a`, Milo 1.2.0, Java 25. These measurements describe the server before
the [runtime simulation](../design/alarm-simulation.md).

## Two producers share the Server notifier

In one 37-second interval, **465 of 472 live Condition notifications came from CTT**. All
11 retained identities stayed in the set. A subscription to Plant on the same server saw
only the seven process notifications. Reducing the plant tick rate alone would miss most
of the traffic. To try this today, subscribe to `Demo/Alarms/Plant` or set
`address-space.ctt.alarms-and-conditions.enabled = false` and restart.

| Client observation | Server | Plant |
| --- | ---: | ---: |
| Retained at refresh near 70 s | 11 | 6 |
| Of those, active | 8 | 3 |
| Live Condition notifications, [80, 117) s | 472 | 7 |
| Distinct retained rows throughout those 37 s | 11 | 6 |
| Changes in severity-first order across 37 one-second comparisons | 22 | 5 |
| Retained at refresh near 170 s | 13 | 8 |
| Retained at refresh near 240 s | 15 | 10 |
| Of those, active | 4 | 4 |

I repeated the run on a fresh instance changing only the CTT alarm switch to false.
The other CTT nodes remained enabled. **Server and Plant both delivered seven live
notifications and five order changes** in the same window. Each refreshed six retained
Conditions at 70 and 118 seconds. This isolates a useful configuration change from any
change to the simulator.

The CTT discrete alarm toggles on every dwell. Four limit alarms move together through
eight samples in 3.2 seconds. Each changes state every 400 ms, yielding about 12.5
notifications/s across the five sources. Their individual Severities stayed fixed. Changes
in activity move rows within ties, including the tie at 500 with several plant conditions.
On the plant, drum level went Low then LowLow, pressure and tank level each backed out
of HighHigh through High to normal, and outlet temperature returned to normal. These
seven updates landed in five one-second buckets.

A separate client observed 30 order changes in 37 seconds for 11 rows. Sampling phase,
cadence and ties matter. The local run does not establish which sources were enabled
on another endpoint. The server controls inputs and Condition transitions. Clients
choose the order.

## How to repeat the measurement

Use a temporary data directory and loopback endpoint. I used the project's
[server builder](https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/test/java/com/digitalpetri/opcua/server/OpcUaTestServerBuilder.java)
and `OpcUaTestClient` over UA TCP with the following overrides to reproduce the shipped
alarm settings. The test harness normally disables both producers. Other optional features
were left at test defaults. The probe measured an isolated instance.

```hocon
address-space {
  alarms { enabled = true, tick-interval = 1 second }
  ctt {
    enabled = true
    alarms-and-conditions {
      enabled = true
      dwell-time = 400 milliseconds
      optional-state-fixtures.enabled = false
    }
  }
}
```

1. Create one 100 ms subscription with two event items, queue size 1,000 each, empty
   where clause. Monitor `Server` and `ns=2;s=Demo.Alarms.Plant` on this build. Start a
   monotonic clock just before synchronizing the items. Record receipt time per item.
2. Select EventType, EventId, Time, SourceNode, SourceName, Message and Severity from
   BaseEventType. Select the NodeId attribute of ConditionType with empty path for
   ConditionId. Also select ConditionName, BranchId, Retain, Quality and the Ids of the
   Active, Acked and Confirmed states from their declaring types. Leave alarms untouched.
3. Call `ConditionType.ConditionRefresh(subscriptionId)` near 1, 70, 170 and 240 s. Separate each
   item's RefreshStart/End and replay from live traffic. In this run all notifications
   for Conditions inside those brackets repeated previously seen EventIds. In general
   live events can interleave.
   The plant's live EventIds also matched those on Server for the same sources.
4. For this comparison use only the live stream, which already had every retained key
   at the 70 s refresh. Maintain one map per item keyed by (ConditionId, BranchId).
   Upsert retained events and remove on false. Take the order just before each integer
   second 80 through 117.
   Sort descending Severity, active first, unacknowledged first, then SourceName,
   ConditionName and IDs ascending. Compare adjacent key lists. Count notifications
   separately from those comparisons. There was no refresh inside this window.

The first mixed run ended early (exit 143, last event at 183.295 s). A full repeat
reproduced the same comparison counts and completed all four refreshes. The table
uses the complete run. For the CTT-off repeat, refresh at 1, 70 and 118 s.
The remaining checks used separate instances with CTT off.

With the plant alone at **20 ms/tick**, no actions, the 40 s refresh contained 18 Condition
notifications for **15 distinct retained keys**, all unacknowledged and all with null BranchId.
One P-101 bearing event appeared twice with the same EventId. Vibration appeared first
at High, then with the earlier HighHigh EventId. Milo's `DefaultConditionManager`
sends RefreshStart, collects snapshots, resolves their scopes and then delivers them.
A live change can arrive between capture and delivery. An arrival-order map would
leave HighHigh on screen even though the process had already returned to High.

## Actions the existing demo makes hard to explain

With a 100 ms plant tick, a client wrote the controls and used EventIds received on the
wire. One tick still represents one simulated second.

* During a retained TK-200 temperature deviation, forcing PLC communication loss raised
  PLC-01.CommunicationAlarm and changed that deviation's Quality to
  `Bad_CommunicationError`. Clearing the force restored Good. The other three tank
  Conditions were unretained and emitted no quality-change notifications.
* Forcing a trip on a healthy running P-101 produced overload, HighHigh vibration, HighHigh
  bearing temperature and command mismatch in the same 100 ms interval. The tripped
  curves start at 8.5 mm/s and 98 °C regardless of the previous sample. A reset written while running
  remained pending and cleared a later forced trip one tick after it began.
* Force, reset and force again without acknowledging. Acknowledge with the first activation's
  EventId returned `Bad_ConditionBranchAlreadyAcked` even though the current alarm was
  unacknowledged. Both activations had a null BranchId. AddComment and Acknowledge
  with fresh EventIds succeeded. Reset left an inactive, acknowledged, unconfirmed,
  retained trip. Confirm produced the final `Retain=false` event.

### Why a falling level can require a second acknowledgement

In another run at 100 ms/tick the client watched `TK-200.LevelAlarm`. It acknowledged
at HighHigh and again after return to normal. These six events came from the same
ConditionId and null BranchId, with InputNode pointing to `TK-200.Level`. The two bits
are the Id properties of HighState and HighHighState.

| Event | High | HighHigh | Severity | LastSeverity | Acked | Retain |
| --- | --- | --- | --- | --- | --- | --- |
| Rising | true | false | 500 | 0 | false | true |
| Rising further | true | true | 900 | 500 | false | true |
| Acknowledged | true | true | 900 | 500 | true | true |
| Falling | true | false | 500 | 900 | false | true |
| Inactive | false | false | 500 | 900 | false | true |
| Acknowledged | false | false | 500 | 900 | true | false |

Milo renewed the acknowledgement when the HighHigh bit dropped. The last two
notifications show why neither Active nor Severity alone determines list membership.

### An open confirmation can span two trips

A separate 100 ms/tick client run checked whether Confirm behaves like Acknowledge
on reactivation. It used EventIds from the P-101 trip notifications.

1. Force trip A, acknowledge it, save the Acknowledged EventId and skip Confirm.
2. Reset and force trip B. The new activation had both Acked and Confirmed false.
   Acknowledge using A's activation EventId returned `Bad_ConditionBranchAlreadyAcked`.
3. Acknowledge B with its own activation EventId. Confirm with **A's Acknowledged
   EventId** returned Good and changed the current active trip to confirmed. Confirm
   with B's Acknowledged EventId then returned `Bad_ConditionBranchAlreadyConfirmed`.

In Milo 1.2.0, a fresh acknowledgement cycle invalidates older acknowledgement
obligations. The confirmation generation only advances when Confirmed changes from
true to false. Here it stayed false across the two trips. These events represent a
single open confirmation on the current branch. A client cannot use them to confirm
two historical occurrences independently.

## What generates those events

| Producer | Current behavior worth keeping or separating |
| --- | --- |
| [Plant fragment][plant] and [factory][factory] | A single guarded tick, seeded models, 15 typed Conditions, equipment sources, area notifiers, engineering units, classes, range checks and writable controls. Disabling one model skips its work while the common tick advances. |
| [B-100][boiler] | A 150 s firing cycle drives level from about 5 to 95%, pressure up to 48 bar and temperature from 260 to 330 °C around a 300 °C setpoint. A separate flame failure does not stop the cycle. |
| [P-101][pump] | 20 s start, 100 s running, 50 s degradation, 60 s tripped, then automatic restart. Command is compared with feedback but does not drive it. The boiler does not lose feed when the pump trips. |
| [TK-200][tank] and [PLC-01][plc] | A 200 s fill/draw, a leak every third cycle, independent temperature, transmitter, I/O and CPU clocks. PLC runs after tank. On restoration it can mark Conditions Good before a fresh sample. The transmitter health input itself can stay Good through lost I/O. |
| [CTT fixtures][ctt] | Five fast base fixtures plus optional slower Confirm and Shelving tests. The optional steady shelving alarm deliberately changes Severity as a heartbeat. The base timing is [tested][ctt-test]. |

The [configuration at `06d903a`][config] enabled both producers. The [existing plant tests][tests]
use a 20 ms tick without CTT. They check topology, registration, scoped live events and refresh,
actions, quality and omission of the disabled plant. They do not measure the combined
default stream. The action test freezes P-101 and gets EventIds directly from the server.
A client-only acceptance test would exercise a different contract.

## Design precedents

The [OPC Foundation workshop][workshop] shows how a client can use area subscriptions
to narrow alarm scope and an equipment control to change behavior. Milo's equipment
already doubles as a notifier, so it makes sense to retain the existing hierarchy.
[Unified Automation's demo][ua-demo] lets a visitor change a heater switch and trace
the resulting temperature alarm. A useful simulation control has a visible process
effect even when the operator has already acknowledged the alarm.

To check the pinned SDK behavior, follow the [dependency source instructions][deps]
and inspect `org.eclipse.milo.opcua.sdk.server.conditions`. Relevant entry points are
`Condition.withStateChange`, `Condition.createRefreshSnapshots`, `ConditionBranch`,
`AcknowledgeableCondition.handleAcknowledge`, `AlarmCondition.applyActive`,
`LimitAlarm.applyActiveTransition` and `ShelvingRuntime`. These describe version
1.2.0. Repeat the action probe when upgrading the SDK.

[workshop]: https://github.com/OPCFoundation/UA-.NETStandard-Samples/blob/master/Workshop/AlarmCondition/README.md
[ua-demo]: https://documentation.unified-automation.com/uasdkc/1.10.3/html/demoserver.html
[deps]: ../dependencies.md

[plant]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/AlarmNodesFragment.java
[factory]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/AlarmNodeFactory.java
[boiler]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/BoilerModel.java
[pump]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PumpModel.java
[tank]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/TankModel.java
[plc]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/alarms/PlcModel.java
[ctt]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/java/com/digitalpetri/opcua/server/namespace/demo/ctt/AlarmsAndConditionsFragment.java
[ctt-test]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/test/java/com/digitalpetri/opcua/server/namespace/demo/ctt/AlarmsAndConditionsFragmentTest.java
[config]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/main/resources/default-server.conf
[tests]: https://github.com/digitalpetri/opc-ua-demo-server/blob/06d903a06f0c9c7586f1c941007f089245736282/src/test/java/com/digitalpetri/opcua/server/namespace/demo/alarms/AlarmNodesIT.java
