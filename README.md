![Docker Pulls](https://img.shields.io/docker/pulls/digitalpetri/opc-ua-demo-server)
 ![Docker Image Version (tag)](https://img.shields.io/docker/v/digitalpetri/opc-ua-demo-server/1.2.1)

# Eclipse Milo OPC UA Demo Server

This is a standalone OPC UA demo server built
using [Eclipse Milo](https://github.com/eclipse-milo/milo).

An internet-facing instance of this demo server is accessible at
`opc.tcp://milo.digitalpetri.com:62541/milo`.

It accepts both unsecured and secured connections. All incoming client certificates are automatically trusted.

Authenticate anonymously or with one of the following credential pairs:

- `User` / `password`
    - roles: `WellKnownRole_AuthenticatedUser`
- `UserA` / `password`
    - roles: `SiteA_Read`, `SiteA_Write`
- `UserB` / `password`
    - roles: `SiteB_Read`, `SiteB_Write`
- `SiteAdmin` / `password`
    - roles: `SiteA_Read`, `SiteB_Read`
- `SecurityAdmin` / `password`
    - roles: `WellKnownRole_SecurityAdmin`

## Building and Running

### Maven + JDK 25

This repository pins Java 25 and Maven versions with `mise`. Install the pinned tools:

```bash
mise install
```

If `mise` reports that the config is not trusted, review `.mise.toml` and run
`mise trust .mise.toml` once before retrying.

Use this path to run the server locally from the command line without an IDE.

From the repository root, build the executable JAR:

```bash
mise exec -- mvn clean package
```

Then start the server:

```bash
mise exec -- java -jar target/opc-ua-demo-server.jar
```

The server process runs until you stop it with `Ctrl-C`. When launched from the repository root,
it creates and uses the local `data` directory, including `data/server.conf` and the security
directories. The default configuration listens on `opc.tcp://localhost:4840/milo`.

### Docker

Published images are available on Docker Hub as `digitalpetri/opc-ua-demo-server`:

- Version tags, such as `1.2.1`, match a [GitHub release](https://github.com/digitalpetri/opc-ua-demo-server/releases).
- `-SNAPSHOT` and `sha-` tags are development builds from `main`.
- `latest` is the most recently published image. It can be a release or a development build.

Use a version tag when you need a stable server and configuration format:

```bash
docker run --rm -it -p 4840:4840 digitalpetri/opc-ua-demo-server:1.2.1
```

In order to have access to the `server.conf` file and security directories, you may want to mount a
volume mapped to the container's `/app/data` directory:

```bash
docker run --rm -it -p 4840:4840 -v /tmp/opc-ua-demo-server-data:/app/data \
  digitalpetri/opc-ua-demo-server:1.2.1
```

To build the Docker image yourself:

```bash
docker build . -t opc-ua-demo-server
```

Start the server from the image you built:

```bash
docker run --rm -it -p 4840:4840 opc-ua-demo-server
```

The volume mount above works the same way with a locally built image.

## Trending signals

Browse **Objects → Demo → Signals**. The 17 read-only signals run automatically on a shared
100 ms clock, independently of the alarm simulation. For smooth curves, use source timestamps,
100 ms sampling, 250 ms publishing, and a queue size of 10. Start with a one-minute chart.

- **Waveforms** — Overlay `Sine`, `Cosine`, and `Triangle` on a −100 to +100 axis. Add
  `Sawtooth` and `Square` to compare transitions. All five repeat every 20 s. Plot the Boolean
  `Pulse` on a separate lane to mark each 10 s half-cycle.
- **Process** — Plot `Setpoint`, `Temperature`, and `TemperatureNoisy` together in °C. The target
  steps between 45 and 75 °C every 12 s. Watch the lag and overshoot alongside `HeaterOutput`
  on a 0–100% axis and `HeaterEnabled` on a Boolean lane. Log `BatchId` with the temperature
  to identify each heating and cooling cycle. This String starts at `B-001` on server startup
  and advances every 24 s when the setpoint rises from 45 to 75 °C.
- **Diagnostics** — Compare `Intermittent` with `Waveforms/Sine` and `Uncertain` with
  `Waveforms/Cosine`. Each 12 s cycle has a 3 s Bad gap on the first trace and a separate
  3 s Uncertain interval with numeric values on the second. Compare `Slow` (10 s holds)
  with `Counter` (Int64, starts at 10 billion on restart, increments once per tick) to check
  logging and notification spacing.

For a missed-peak test, monitor `Diagnostics/Spikes` twice. Use 100 ms sampling and 1,000 ms
publishing for both items. Set one queue size to 1 and the other to 20. Both should show the
1.5 s peaks at 80%. The larger queue also retains the 200 ms peaks at 100% that the smaller
queue can miss. Watch several cycles, since a short peak can fall on a publishing boundary.

For Data Access clients, the analog items expose `EngineeringUnits` and `EURange`. Temperature
signals use 30–90 °C and heater power uses 0–100%. `Slow` adds a calculation `Definition` and
`ValuePrecision` of 0 for whole percentages. `HeaterEnabled` is a `TwoStateDiscreteType` with
English labels “Heating” and “Off”. `Pulse` and `Counter` are plain Boolean and Int64 variables.

String NodeIds follow the browse path, for example `Demo.Signals.Process.Temperature`.
Resolve the namespace index from `urn:opc:eclipse:milo:opc-ua-demo-server:namespace:demo`.

## Configuration

### Server

On startup the server loads its configuration from the active data directory. When run with
`java -jar` from the repository root, this is `data/server.conf`. When run in Docker, this is
`/app/data/server.conf`. If the file doesn't exist, the default configuration from
`src/main/resources/default-server.conf` will be copied to that location.

The server configuration file is in HOCON format and its configuration keys and values are
documented with comments.

The server merges `server.conf` over its built-in defaults, so the file only needs the settings you
want to change. Prefer a file that contains only your overrides:

```hocon
endpoint-address-list = ["demo.example.com"]
certificate-hostname-list = ["demo.example.com"]
```

An override-only file keeps working when you upgrade, because new settings come from the built-in
defaults of the version you run.

If you copy the full default configuration instead, copy it from the release tag that matches your
server or image version, for example
[`v1.2.1`](https://github.com/digitalpetri/opc-ua-demo-server/blob/v1.2.1/src/main/resources/default-server.conf).
The copy on `main` can be ahead of the newest release. For example, it lists security policies
that older releases don't support, and those releases fail at startup with
`No enum constant ... SecurityPolicy`.

The same applies to the full `server.conf` that the server writes on first run. Before you start an
older version with a data directory that a newer version created, reduce `server.conf` to your
overrides or replace it with the default configuration for the older version.

### Alarms and Conditions

Subscribe to events on `Demo/Alarms/Plant` and call `ConditionRefresh` on
`ConditionType` for the subscription. Subscribe to `PowerHouse`, `TankFarm` or one
machine to narrow the scope. `Server` sees all enabled event producers.

The plant starts in **Automatic** mode. Pump vibration and tank level each go High
and return to normal, with one change every 45 seconds. Browse to
**`Demo/Alarms/Simulation`** to read `Mode`, `Scenario`, `Phase`, `ElapsedSeconds`,
`Paused`, `NextAction` and `CanControl`. Use its Methods to change the shared simulation without
restarting the server.

`Mode`, `Scenario` and `Phase` use custom OPC UA Enumerations. The examples below
use their symbolic names. In a client that displays raw values, send the matching
`Int32` code. Read the DataType's `EnumStrings` or `DataTypeDefinition` for the labels.

| Method | Int32 code | Effect |
| --- | --- | --- |
| `SetMode(Off)` | 0 | Park the inputs at normal values. The plant stays browsable and outstanding operator work stays visible. |
| `SetMode(Manual)` | 1 | Start with healthy equipment. Choose a fault from `AvailableScenarios`. |
| `SetMode(Automatic)` | 2 | Resume the cycle and release control. |

In Automatic or Manual mode, `SetPaused(true)` pauses the clock. Use `Step(seconds)`
to advance 1 to 60 simulated seconds at a time.

To inspect a tank filling too far, try these calls on `Simulation` in one session.

1. Call `SetMode(Manual)`, `SetPaused(true)` and `Start(TankFill)`.
   The scenario code for TankFill is 2.
2. Call `Step(30)` to reach High at 85%. Call `Step(30)` again for HighHigh at
   95%. Acknowledge the level alarm. Both limits belong to the same Condition.
3. Call `Recover()` and `Step(5)`. Level drops below 93% and HighHigh clears.
   High is still active and needs a fresh acknowledgement.
4. Call `Step(45)` to return to Ready. Refresh to see any outstanding work.
   Call `SetMode(Automatic)` when finished.

Any session, including an anonymous one, can take control while the plant runs
in Automatic mode. Other sessions read `CanControl` as false. They can still subscribe,
comment and acknowledge alarms. The plant returns to Automatic mode when the
controlling session closes, expires or goes 15 minutes without a successful Simulation
command. Shelving timers always use real time.

The [simulation guide](docs/design/alarm-simulation.md) covers all 11 scenarios, pump
reset, communication loss and the 15 Conditions.

#### Upgrading

The old `address-space.alarms.profile` and `tick-interval` keys have no effect.
Process inputs and setpoints are read-only. Use the Simulation Methods in place of
per-machine switches and force writes. Existing configuration files stay intact.

CTT alarm fixtures are opt-in. Older files may explicitly enable them. Set
`address-space.ctt.alarms-and-conditions.enabled = false` to silence their rapid
events while keeping other CTT nodes. For focused CTT alarm tests, omit the entire
plant with `address-space.alarms.enabled = false` and enable both
`address-space.ctt.enabled` and `address-space.ctt.alarms-and-conditions.enabled`.

### Alias Names

OPC UA Part 17 Alias Names support is enabled by default. The server publishes two categories under
the standard `TagVariables` category:

- `MiloDemoStatic` contains `Demo.Static.<Type>` aliases for fixed, writable Variables under
  `ns=2;s=Demo.Values.Builtin.Scalar.<Type>`. This category follows `address-space.values.enabled`.
- `MiloDemoDynamic` contains `Demo.Dynamic.<Type>` aliases for changing, read-only Variables under
  `ns=2;s=Demo.Dynamic.<Type>`. This category follows `address-space.dynamic.enabled`.

Both categories cover `Boolean`, `Int32`, `UInt32`, `Double`, `String`, and `DateTime`, for twelve
aliases with the default configuration.

Clients can search from the standard `Aliases` Object with `FindAlias` or the optional
`FindAliasVerbose` Method. Client-driven Add/Delete Methods are not enabled. The category
`LastChange` versions are stored at `aliases/versions.properties` under the active data directory.
Set `address-space.aliases.enabled=false` to remove the standard Aliases entry point and disable the
feature.

### Security

The server's application instance certificate is stored in the KeyStore at
`security/pki/certificates.pfx` under the active data directory. If the server starts and this file
doesn't exist it will generate a new one.

Issuer and trusted certificates are managed using the standard OPC UA PKI layout found at
`security/pki/issuer` and `security/pki/trusted` under the active data directory.

Certificates from untrusted clients can be found at `security/rejected` under the active data
directory after they have attempted to connect at least once. Moving a client certificate to
`security/pki/trusted/certs` will mark it "trusted" and allow the client to connect with security
enabled.

These directories are monitored by the server and changes will be picked up automatically.

### GDS application registration

Application registration is opt-in and independent of `gds-push-enabled`. Add overrides to
`data/server.conf` (or the active data directory):

```hocon
gds.registration {
  enabled = true
  endpoint-url = "opc.tcp://gds.example.com:58810/GlobalDiscoveryServer"
  security-policy = "Basic256Sha256"
  identity {
    username = "demo-registration"
    password = ${GDS_REGISTRATION_PASSWORD}
  }
  discovery-url-list = ["opc.tcp://demo.example.com:4840/milo"]
}
```

The GDS account needs DiscoveryAdmin or ApplicationAdmin permission. For a GDS that grants
registration to anonymous sessions, set `identity.type = "anonymous"`; `username` and `password`
are then ignored. Registration always uses SignAndEncrypt and the exact configured policy, including
for anonymous sessions. Supported policies are `Basic256Sha256`, `Aes128_Sha256_RsaOaep`, and
`Aes256_Sha256_RsaPss`. A failed username login never falls back to anonymous, and there is no
security downgrade fallback. These credentials authenticate to the GDS and do not change this server's incoming
`SecurityAdmin` account.

Before enabling registration, install the GDS certificate in `security/pki/trusted/certs`, or trust
its issuing CA and supply the issuer chain and current CRLs in the application PKI directories.
Trust the demo's application certificate at the GDS as well. Outgoing connections validate trust,
ApplicationUri, hostname, validity, and certificate usage even when `trust-all-certificates=true`.
Application certificates, including push replacements, must support client authentication as well
as server authentication. Rejected GDS certificates appear in `security/rejected`; approving trust
allows a later retry to succeed without restarting.

An empty `discovery-url-list` uses the running server's discovery URLs. Supply an override for NAT
or external DNS, and ensure those URLs are reachable from the GDS's clients. Duplicate URLs are
removed. URL paths are preserved, and advertised GDS endpoint hostnames are not rewritten.

After endpoint binding, a dedicated worker looks up this server's persistent ApplicationUri and
registers it if absent. A matching record is reused. Identity conflicts or multiple matching
records require operator action. Metadata differences report the field names; set
`gds.registration.update-existing=true` only when this configuration should manage the existing
record's names, discovery URLs, and capabilities. Identity conflicts cannot be overridden.

Defaults are `request-timeout=10 seconds`, `attempt-timeout=60 seconds`, and
`retry-interval=30 seconds`. Durations must be positive whole milliseconds; attempt timeout must
be at least request timeout, which is limited to UInt32 milliseconds. Transport, timeout, trust,
and temporary availability failures retry after the preceding attempt finishes. Authentication,
authorization, unsupported methods/endpoints, and record conflicts stop registration until
restart. Remote failures leave the demo server available. Repeated identical failures log at DEBUG
following the first WARN.

Successful registration saves credential-free JSON to `gds/registration.json` under the data
directory using an atomic replacement. The ApplicationId includes its namespace URI. Every startup
still looks up the remote record, so deleting or corrupting the local file cannot cause a duplicate
registration. A local persistence failure retries lookup and persistence. There is no periodic
renewal or unregister on shutdown; remove obsolete directory entries at the GDS. Remote deletion
is repaired on the next startup.

User configuration is merged with shipped defaults and resolved for environment substitutions.
Unresolved required substitutions fail configuration loading even in a disabled section. Keep
placeholder strings in disabled configurations or supply the referenced environment variables.
An absent or disabled registration section creates no registration client, worker, or state file.

Directory registration does not select the application for push management or configure the GDS's
credentials for incoming management sessions. Configure those separately at the GDS. Certificate
pulling, multiple GDS targets, and configuration reload are not supported.

### GDS push management

With `gds-push-enabled = true` (the default) the standard `ServerConfiguration` Object accepts
certificate and trust list updates from a Global Discovery Server or any other client holding the
`SecurityAdmin` role (user `SecurityAdmin`, password `password`), following the push model of
OPC 10000-12 7.10.

The server implements the OPC 10000-12 7.10.2 transaction model and reports `SupportsTransactions =
true`. `UpdateCertificate` and a TrustList `CloseAndUpdate` stage their changes in the calling
session's transaction and return `ApplyChangesRequired = true`. Nothing takes effect until that
session calls `ApplyChanges`, which installs every staged change, re-resolves the advertised
endpoints so `GetEndpoints` and new secure channels use the new certificates, and then, after a short
grace period, closes sessions whose secure channel was established with a certificate that was
replaced. Those clients must call `GetEndpoints` again and reconnect. `CancelChanges`, or closing the
session, discards staged changes. The `TransactionDiagnostics` Object reports the outcome of the
current or most recent transaction. No restart is needed after provisioning.

If an unexpected storage or endpoint-refresh failure occurs during `ApplyChanges`, successful
changes remain installed. The transaction ends and `TransactionDiagnostics` reports the failure;
`CancelChanges` cannot undo changes already applied. Read the installed certificates and trust
lists, then stage a new transaction to complete the update or restore the previous contents.

