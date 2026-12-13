package com.digitalpetri.opcua.server;

import static org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig.USER_TOKEN_POLICY_ANONYMOUS;
import static org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig.USER_TOKEN_POLICY_USERNAME;
import static org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig.USER_TOKEN_POLICY_X509;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.util.StatusPrinter2;
import com.digitalpetri.opcua.server.aliases.AliasSupport;
import com.digitalpetri.opcua.server.gds.GdsRegistrationConfig;
import com.digitalpetri.opcua.server.gds.GdsRegistrationService;
import com.digitalpetri.opcua.server.namespace.demo.DemoNamespace;
import com.digitalpetri.opcua.server.namespace.test.DataTypeTestNamespace;
import com.digitalpetri.opcua.server.objects.ServerConfigurationObject;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigException;
import com.typesafe.config.ConfigFactory;
import com.typesafe.config.ConfigParseOptions;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.Security;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneRules;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.eclipse.milo.opcua.sdk.server.AbstractLifecycle;
import org.eclipse.milo.opcua.sdk.server.EndpointCertificateConfig;
import org.eclipse.milo.opcua.sdk.server.EndpointConfig;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig;
import org.eclipse.milo.opcua.sdk.server.RoleMapper;
import org.eclipse.milo.opcua.sdk.server.identity.AnonymousIdentityValidator;
import org.eclipse.milo.opcua.sdk.server.identity.CompositeValidator;
import org.eclipse.milo.opcua.sdk.server.identity.Identity;
import org.eclipse.milo.opcua.sdk.server.identity.Identity.AnonymousIdentity;
import org.eclipse.milo.opcua.sdk.server.identity.Identity.UsernameIdentity;
import org.eclipse.milo.opcua.sdk.server.identity.UsernameIdentityValidator;
import org.eclipse.milo.opcua.sdk.server.identity.X509IdentityValidator;
import org.eclipse.milo.opcua.sdk.server.model.objects.ServerConfigurationTypeNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.sdk.server.nodes.filters.AttributeFilters;
import org.eclipse.milo.opcua.sdk.server.util.HostnameUtil;
import org.eclipse.milo.opcua.stack.core.NodeIds;
import org.eclipse.milo.opcua.stack.core.Stack;
import org.eclipse.milo.opcua.stack.core.security.CertificateManager;
import org.eclipse.milo.opcua.stack.core.security.CertificateQuarantine;
import org.eclipse.milo.opcua.stack.core.security.CertificateValidator;
import org.eclipse.milo.opcua.stack.core.security.DefaultCertificateGroup;
import org.eclipse.milo.opcua.stack.core.security.DefaultCertificateManager;
import org.eclipse.milo.opcua.stack.core.security.DefaultServerCertificateValidator;
import org.eclipse.milo.opcua.stack.core.security.FileBasedCertificateQuarantine;
import org.eclipse.milo.opcua.stack.core.security.FileBasedTrustListManager;
import org.eclipse.milo.opcua.stack.core.security.KeyStoreCertificateStore;
import org.eclipse.milo.opcua.stack.core.security.MemoryCertificateQuarantine;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicy;
import org.eclipse.milo.opcua.stack.core.security.SecurityPolicyProfile;
import org.eclipse.milo.opcua.stack.core.security.TrustListManager;
import org.eclipse.milo.opcua.stack.core.transport.TransportProfile;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.DateTime;
import org.eclipse.milo.opcua.stack.core.types.builtin.LocalizedText;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.enumerated.MessageSecurityMode;
import org.eclipse.milo.opcua.stack.core.types.enumerated.UserTokenType;
import org.eclipse.milo.opcua.stack.core.types.structured.BuildInfo;
import org.eclipse.milo.opcua.stack.core.types.structured.TimeZoneDataType;
import org.eclipse.milo.opcua.stack.core.types.structured.UserTokenPolicy;
import org.eclipse.milo.opcua.stack.core.util.ManifestUtil;
import org.eclipse.milo.opcua.stack.core.util.validation.ValidationCheck;
import org.eclipse.milo.opcua.stack.transport.server.OpcServerTransportFactory;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransport;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransportConfig;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class OpcUaDemoServer extends AbstractLifecycle {

  private static final String APPLICATION_URI_BASE = "urn:opc:eclipse:milo:opc-ua-demo-server";

  private static final String PRODUCT_URI = "https://github.com/digitalpetri/opc-ua-demo-server";

  private static final String PROPERTY_BUILD_DATE = "X-Server-Build-Date";
  private static final String PROPERTY_BUILD_NUMBER = "X-Server-Build-Number";
  private static final String PROPERTY_SOFTWARE_VERSION = "X-Server-Software-Version";

  /*
   * These well-known instances are optional or conditional entry points for functionality the
   * demo server does not provide. Keeping the standard ObjectTypes and DataTypes in namespace 0
   * does not require exposing the corresponding Server Object instances.
   */
  private static final List<NodeId> UNSUPPORTED_STANDARD_SERVER_NODES =
      List.of(
          // OPC 10000-5 §6.3.1: optional SessionlessInvoke/versioning and state-change features.
          NodeIds.Server_UrisVersion,
          NodeIds.Server_EstimatedReturnTime,
          NodeIds.Server_SetSubscriptionDurable,
          NodeIds.Server_RequestServerStateChange,
          // OPC 10000-19 §8.1: optional dictionary browse entry point.
          NodeIds.Dictionaries,
          // OPC 10000-8 §6.2: entry point for server-managed QuantityType/UnitType instances.
          NodeIds.Quantities,
          // OPC 10000-11 §5.7.3: required only for historical nodes without own configuration.
          NodeIds.DefaultHAConfiguration,
          NodeIds.DefaultHEConfiguration,
          // OPC 10000-14 §9.1.3.1: root of PubSub configuration and operation.
          NodeIds.PublishSubscribe,
          // OPC 10000-22 §5.4.1: entry point for exposed physical or logical resources.
          NodeIds.Resources,
          // OPC 10000-26 §7.2: aggregate LogObject for server log records.
          NodeIds.ServerLog);

  private final OpcUaServer server;

  private final @Nullable GdsRegistrationService registrationService;

  /*
   * Each of these watches its directories, holding an inotify instance and a thread, until it is
   * closed. Nothing in the SDK closes them, so this lifecycle does.
   */
  private final FileBasedTrustListManager trustListManager;
  private final FileBasedTrustListManager userTrustListManager;

  public OpcUaDemoServer(Path dataDirPath, Config config) throws Exception {
    this(dataDirPath, config, createDefaultTransportFactory());
  }

  OpcUaDemoServer(Path dataDirPath, Config config, OpcServerTransportFactory transportFactory)
      throws Exception {

    // Older default configurations included an empty target list.
    String targetList = "reverse-connect.target-list";
    if (config.hasPath(targetList) && !config.getList(targetList).isEmpty()) {
      throw new ConfigException.BadValue(
          targetList,
          "Milo 1.2.0 removed Reverse Connect. Remove the targets and use client-initiated connections.");
    }

    Optional<GdsRegistrationConfig> registrationConfig = GdsRegistrationConfig.fromConfig(config);

    Path securityDirPath = dataDirPath.resolve("security");
    Path pkiDirPath = securityDirPath.resolve("pki");
    Path userPkiDirPath = securityDirPath.resolve("pki-user");

    if (!pkiDirPath.toFile().exists() && !pkiDirPath.toFile().mkdirs()) {
      throw new RuntimeException("failed to resolve or create pki dir: " + pkiDirPath);
    }
    if (!userPkiDirPath.toFile().exists() && !userPkiDirPath.toFile().mkdirs()) {
      throw new RuntimeException("failed to resolve or create user pki dir: " + userPkiDirPath);
    }

    Stack.ConnectionLimits.RATE_LIMIT_ENABLED = config.getBoolean("rate-limit-enabled");

    UUID applicationUuid = readOrCreateApplicationUuid(dataDirPath);
    String applicationUri = "%s:%s".formatted(APPLICATION_URI_BASE, applicationUuid);

    var certificateStore =
        KeyStoreCertificateStore.createAndInitialize(
            new KeyStoreCertificateStore.Settings(
                pkiDirPath.resolve("certificates.pfx"),
                "password"::toCharArray,
                _ -> "password".toCharArray()));

    Path rejectedDirPath = securityDirPath.resolve("rejected");
    if (!rejectedDirPath.toFile().exists() && !rejectedDirPath.toFile().mkdirs()) {
      throw new RuntimeException("failed to resolve or create rejected dir: " + rejectedDirPath);
    }
    CertificateQuarantine certificateQuarantine =
        new FileBasedCertificateQuarantine(rejectedDirPath.toFile());

    trustListManager = FileBasedTrustListManager.createAndInitialize(pkiDirPath);
    try {
      userTrustListManager = FileBasedTrustListManager.createAndInitialize(userPkiDirPath);
    } catch (Exception | Error e) {
      closeAfterConstructionFailure(e, trustListManager);
      throw e;
    }

    try {
      final CertificateValidator certificateValidator;

      if (config.getBoolean("trust-all-certificates")) {
        certificateValidator =
            (chain, _, _) -> {

              // Accept incoming certificates without granting trust to outgoing GDS connections.
              LoggerFactory.getLogger(OpcUaDemoServer.class)
                  .info("Skipping validation for certificate chain:");

              for (int i = 0; i < chain.size(); i++) {
                X509Certificate certificate = chain.get(i);

                LoggerFactory.getLogger(OpcUaDemoServer.class)
                    .info("  certificate[{}]: {}", i, certificate.getSubjectX500Principal());
              }
            };
      } else {
        certificateValidator =
            new DefaultServerCertificateValidator(
                trustListManager, ValidationCheck.ALL_OPTIONAL_CHECKS, certificateQuarantine);
      }

      List<SecurityPolicy> configuredSecurityPolicies = getSecurityPolicies(config);
      var supportedCertificateTypeIds = new LinkedHashSet<NodeId>();
      supportedCertificateTypeIds.add(NodeIds.RsaSha256ApplicationCertificateType);

      for (SecurityPolicy securityPolicy : configuredSecurityPolicies) {
        SecurityPolicyProfile profile = securityPolicy.getProfile();

        if (profile.publicKeyAlgorithm() == SecurityPolicyProfile.PublicKeyAlgorithm.ECC) {
          NodeId certificateTypeId =
              profile
                  .preferredCertificateTypeId()
                  .orElseThrow(() ->
                      new IllegalStateException(
                          "ECC security policy has no certificate type: " + securityPolicy));

          supportedCertificateTypeIds.add(certificateTypeId);
        }
      }

      var certificateFactory =
          new DemoCertificateFactory(applicationUri, () -> getCertificateHostnames(config));

      var defaultApplicationGroup =
          new DefaultCertificateGroup(
              trustListManager,
              certificateStore,
              certificateQuarantine,
              certificateValidator,
              List.copyOf(supportedCertificateTypeIds));

      // Provisioning is the application's responsibility. A first start needs certificates for
      // every supported type.
      certificateFactory.createMissingCertificates(defaultApplicationGroup);

      CertificateManager certificateManager =
          new DefaultCertificateManager(defaultApplicationGroup);

      Set<EndpointConfig> endpointConfigs = createEndpointConfigs(config);

      var serverConfigBuilder = OpcUaServerConfig.builder();
      serverConfigBuilder
          .setProductUri(PRODUCT_URI)
          .setApplicationUri(applicationUri)
          .setApplicationName(LocalizedText.english("Eclipse Milo OPC UA Demo Server"))
          .setBuildInfo(createBuildInfo())
          .setEndpoints(endpointConfigs)
          .setCertificateManager(certificateManager)
          .setIdentityValidator(
              new CompositeValidator(
                  AnonymousIdentityValidator.INSTANCE,
                  createUsernameIdentityValidator(),
                  createX509IdentityValidator(userTrustListManager)))
          .setRoleMapper(new DemoRoleMapper())
          .setLimits(new DemoConfigLimits());

      server = new OpcUaServer(serverConfigBuilder.build(), transportFactory);
      registrationService =
          registrationConfig
              .map(c -> new GdsRegistrationService(server, c, dataDirPath))
              .orElse(null);

      server.getNamespaceTable().set(2, DemoNamespace.NAMESPACE_URI);

      /*
       * Address-space components are registered as SDK lifecycle participants. Registration runs
       * separately after endpoint binding. The server starts participants in registration order once
       * the standard address space and event facilities are ready but before any endpoint binds, so
       * clients never observe a partially built address space, and it stops the ones that started, in
       * reverse order, during startup rollback or shutdown.
       */

      boolean valuesEnabled = config.getBoolean("address-space.values.enabled");
      boolean constraintsEnabled = config.getBoolean("address-space.constraints.enabled");

      if (valuesEnabled || constraintsEnabled) {
        server.getNamespaceTable().set(3, DataTypeTestNamespace.NAMESPACE_URI);
        server.addLifecycleParticipant(new DataTypeTestNamespace(server));
      }

      var demoNamespace = new DemoNamespace(server, config);
      server.addLifecycleParticipant(demoNamespace);

      boolean gdsPushEnabled = config.getBoolean("gds-push-enabled");

      if (gdsPushEnabled) {
        ServerConfigurationTypeNode serverConfigurationNode =
            server
                .getAddressSpaceManager()
                .getManagedNode(NodeIds.ServerConfiguration)
                .map(ServerConfigurationTypeNode.class::cast)
                .orElseThrow();

        server.addLifecycleParticipant(
            new ServerConfigurationObject(server, serverConfigurationNode, certificateFactory));
      }

      boolean aliasesEnabled = config.getBoolean("address-space.aliases.enabled");

      if (aliasesEnabled) {
        // Registered after the demo namespace because AliasManager rejects an alias whose target
        // Node does not exist yet.
        server.addLifecycleParticipant(
            new AliasSupport(
                server,
                demoNamespace,
                dataDirPath,
                config.getBoolean("address-space.aliases.find-alias-verbose-enabled"),
                valuesEnabled,
                config.getBoolean("address-space.dynamic.enabled")));
      }

      configureStandardServerNodes(gdsPushEnabled);

      if (!aliasesEnabled) {
        server.getAddressSpaceManager().getManagedNode(NodeIds.Aliases).ifPresent(UaNode::delete);
      }
      server.getAddressSpaceManager().getManagedNode(NodeIds.Locations).ifPresent(UaNode::delete);
    } catch (Exception | Error e) {
      closeAfterConstructionFailure(e, trustListManager, userTrustListManager);
      throw e;
    }
  }

  private static void closeAfterConstructionFailure(
      Throwable failure, FileBasedTrustListManager... managers) {
    for (FileBasedTrustListManager manager : managers) {
      try {
        manager.close();
      } catch (IOException e) {
        failure.addSuppressed(e);
      }
    }
  }

  private static OpcServerTransportFactory createDefaultTransportFactory() {
    return transportProfile -> {
      if (transportProfile == TransportProfile.TCP_UASC_UABINARY) {
        OpcTcpServerTransportConfig transportConfig =
            OpcTcpServerTransportConfig.newBuilder().build();

        return new OpcTcpServerTransport(transportConfig);
      }
      return null;
    };
  }

  @Override
  protected void onStartup() {
    try {
      startServer();
    } catch (RuntimeException | Error e) {
      // A failed startup leaves this lifecycle stopped, so onShutdown() never runs to close these.
      closeTrustListManagers();
      throw e;
    }
  }

  private void startServer() {
    // The SDK starts every registered participant and rolls the started ones back if any of them,
    // or the rest of startup, fails. Joining is what makes such a failure, or a configuration that
    // binds no endpoint at all, visible here instead of only in the log.
    await(server.startup(), "startup");
    try {
      if (registrationService != null) {
        registrationService.start();
      }
    } catch (RuntimeException | Error e) {
      try {
        registrationService.close();
      } finally {
        try {
          await(server.shutdown(), "startup rollback");
        } catch (RuntimeException cleanup) {
          e.addSuppressed(cleanup);
        }
      }
      throw e;
    }
  }

  @Override
  protected void onShutdown() {
    // OpcUaServer.shutdown() unbinds transports, closes sessions,
    // then stops the participants in reverse registration order while the standard address space
    // is still in place.
    try {
      if (registrationService != null) {
        registrationService.close();
      }
    } finally {
      try {
        await(server.shutdown(), "shutdown");
      } finally {
        closeTrustListManagers();
      }
    }
  }

  private void closeTrustListManagers() {
    for (FileBasedTrustListManager manager : List.of(trustListManager, userTrustListManager)) {
      try {
        manager.close();
      } catch (IOException e) {
        LoggerFactory.getLogger(OpcUaDemoServer.class).warn("Failed to close trust list", e);
      }
    }
  }

  private static void await(CompletableFuture<OpcUaServer> future, String operation) {
    try {
      future.join();
    } catch (CompletionException e) {
      Throwable cause = e.getCause() != null ? e.getCause() : e;

      throw new RuntimeException(
          "OPC UA server %s failed: %s".formatted(operation, cause.getMessage()), cause);
    }
  }

  /**
   * Get the underlying {@link OpcUaServer}.
   *
   * @return the underlying {@link OpcUaServer}.
   */
  public OpcUaServer getServer() {
    return server;
  }

  private void configureStandardServerNodes(boolean gdsPushEnabled) {
    /*
     * OPC 10000-5 §6.3.1 defines LocalTime as an optional TimeZoneDataType. OPC 10000-3 §8.28
     * defines its UTC offset in minutes and whether daylight saving time is included in that
     * offset. A read filter keeps both fields current when the JVM default time zone or DST state
     * changes.
     */
    UaVariableNode localTimeNode =
        server
            .getAddressSpaceManager()
            .getManagedNode(NodeIds.Server_LocalTime)
            .map(UaVariableNode.class::cast)
            .orElseThrow();

    localTimeNode
        .getFilterChain()
        .addLast(
            AttributeFilters.getValue(
                _ -> new DataValue(new Variant(localTime(ZoneId.systemDefault(), Instant.now())))));

    UNSUPPORTED_STANDARD_SERVER_NODES.forEach(
        nodeId -> server.getAddressSpaceManager().getManagedNode(nodeId).ifPresent(UaNode::delete));

    // OPC 10000-12 §7.10.4 ties this well-known instance to Push Management support.
    if (!gdsPushEnabled) {
      server
          .getAddressSpaceManager()
          .getManagedNode(NodeIds.ServerConfiguration)
          .ifPresent(UaNode::delete);
    }
  }

  static TimeZoneDataType localTime(ZoneId zoneId, Instant instant) {
    ZoneRules rules = zoneId.getRules();
    short offsetMinutes = (short) (rules.getOffset(instant).getTotalSeconds() / 60);

    return new TimeZoneDataType(offsetMinutes, rules.isDaylightSavings(instant));
  }

  private UsernameIdentityValidator createUsernameIdentityValidator() {
    return new UsernameIdentityValidator(authenticationChallenge -> {
      String username = authenticationChallenge.getUsername();
      String password = authenticationChallenge.getPassword();

      var validUser = "User".equals(username) && "password".equals(password);
      var validUserA = "UserA".equals(username) && "password".equals(password);
      var validUserB = "UserB".equals(username) && "password".equals(password);
      var validSiteAdmin = "SiteAdmin".equals(username) && "password".equals(password);
      var validSecurityAdmin = "SecurityAdmin".equals(username) && "password".equals(password);

      return validUser || validUserA || validUserB || validSiteAdmin || validSecurityAdmin;
    });
  }

  private X509IdentityValidator createX509IdentityValidator(TrustListManager userTrustListManager) {
    // Milo always enforces established revocation; this set controls only optional checks.
    var validator =
        new DefaultServerCertificateValidator(
            userTrustListManager,
            Set.of(ValidationCheck.VALIDITY),
            new MemoryCertificateQuarantine());

    Predicate<X509Certificate> validate =
        certificate -> {
          try {
            validator.validateCertificateChain(List.of(certificate), null, null);
            return true;
          } catch (Exception e) {
            return false;
          }
        };

    return new X509IdentityValidator(validate);
  }

  private BuildInfo createBuildInfo() {
    var dateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'");
    dateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));

    var manufacturerName = "digitalpetri";
    var productName = "Eclipse Milo OPC UA Demo Server";

    String softwareVersion = readSoftwareVersion().orElse("dev");
    String buildNumber =
        readBuildProperty(BuildProperties.BUILD_NUMBER, PROPERTY_BUILD_NUMBER).orElse("dev");
    DateTime buildDate =
        readBuildProperty(BuildProperties.BUILD_DATE, PROPERTY_BUILD_DATE)
            .map(date -> {
              try {
                return new DateTime(dateFormat.parse(date));
              } catch (Throwable t) {
                return DateTime.NULL_VALUE;
              }
            })
            .orElse(DateTime.NULL_VALUE);

    return new BuildInfo(
        PRODUCT_URI, manufacturerName, productName, softwareVersion, buildNumber, buildDate);
  }

  private static Optional<String> readSoftwareVersion() {
    return readBuildProperty(BuildProperties.SOFTWARE_VERSION, PROPERTY_SOFTWARE_VERSION);
  }

  /**
   * Reads build metadata, preferring the filtered {@code build-info.properties} resource and
   * falling back to the shaded JAR's manifest.
   *
   * @param propertyKey the {@link BuildProperties} key.
   * @param manifestAttribute the manifest attribute holding the same value.
   * @return the value, or empty if neither source has it.
   */
  private static Optional<String> readBuildProperty(String propertyKey, String manifestAttribute) {
    return BuildProperties.read(propertyKey).or(() -> ManifestUtil.read(manifestAttribute));
  }

  private Set<EndpointConfig> createEndpointConfigs(Config config) {
    var endpointConfigs = new LinkedHashSet<EndpointConfig>();

    List<String> bindAddresses = config.getStringList("bind-address-list");
    int bindPort = config.getInt("bind-port");
    List<SecurityPolicy> securityPolicies = getSecurityPolicies(config);
    List<String> securityModes = config.getStringList("security-mode-list");

    for (String bindAddress : bindAddresses) {
      Set<String> hostnames = getEndpointHostnames(config);

      for (String hostname : hostnames) {
        EndpointConfig.Builder baseBuilder = EndpointConfig.newBuilder();
        baseBuilder
            .setTransportProfile(TransportProfile.TCP_UASC_UABINARY)
            .setBindAddress(bindAddress)
            .setBindPort(bindPort)
            .setHostname(hostname)
            .setPath("/milo");

        for (SecurityPolicy securityPolicy : securityPolicies) {
          EndpointConfig.Builder policyBuilder = baseBuilder.copy();
          policyBuilder.setSecurityPolicy(securityPolicy);
          addTokenPolicies(policyBuilder, securityPolicy);

          // No endpoint gets a fixed certificate. A managed identity is re-selected from the
          // DefaultApplicationGroup whenever the endpoint cache is reset, so a certificate pushed
          // by
          // a GDS reaches every endpoint; a fixed certificate would stay stale until restart.
          if (securityPolicy == SecurityPolicy.None) {
            // Left implicit: the SDK selects the RSA certificate encrypted UserName tokens need
            // and,
            // if none is available, still advertises the endpoint without one.
            endpointConfigs.add(policyBuilder.setSecurityMode(MessageSecurityMode.None).build());
          } else {
            // Explicit: select the RSA or ECC type preferred by this endpoint's security policy.
            policyBuilder.setEndpointCertificateConfig(
                EndpointCertificateConfig.newBuilder().build());

            for (String securityModeString : securityModes) {
              MessageSecurityMode securityMode = MessageSecurityMode.valueOf(securityModeString);

              if (securityMode == MessageSecurityMode.None) {
                // At this point, SecurityPolicy != None, so we ignore MessageSecurityMode.None.
                continue;
              }

              endpointConfigs.add(policyBuilder.copy().setSecurityMode(securityMode).build());
            }
          }
        }

        // Expose a discovery-specific endpoint with no security.
        // Usage of the "/discovery" suffix is defined by OPC UA Part 6.

        EndpointConfig.Builder discoveryBuilder =
            baseBuilder
                .copy()
                .setPath("/milo/discovery")
                .setSecurityPolicy(SecurityPolicy.None)
                .setSecurityMode(MessageSecurityMode.None)
                .addTokenPolicies(
                    USER_TOKEN_POLICY_ANONYMOUS,
                    USER_TOKEN_POLICY_USERNAME,
                    USER_TOKEN_POLICY_X509);

        endpointConfigs.add(discoveryBuilder.build());
      }
    }

    return endpointConfigs;
  }

  private static List<SecurityPolicy> getSecurityPolicies(Config config) {
    return config.getStringList("security-policy-list").stream()
        .map(SecurityPolicy::valueOf)
        .toList();
  }

  private static void addTokenPolicies(
      EndpointConfig.Builder builder, SecurityPolicy securityPolicy) {

    if (securityPolicy == SecurityPolicy.None) {
      // Tokens still need RSA password encryption and certificate signatures on unsecured channels.
      builder.addTokenPolicies(
          USER_TOKEN_POLICY_ANONYMOUS, USER_TOKEN_POLICY_USERNAME, USER_TOKEN_POLICY_X509);
    } else {
      builder.addTokenPolicies(
          USER_TOKEN_POLICY_ANONYMOUS,
          new UserTokenPolicy(
              "username", UserTokenType.UserName, null, null, securityPolicy.getUri()),
          new UserTokenPolicy(
              "certificate", UserTokenType.Certificate, null, null, securityPolicy.getUri()));
    }
  }

  private Set<String> getEndpointHostnames(Config config) {
    Set<String> hostnames = new LinkedHashSet<>();

    for (String hostname : config.getStringList("endpoint-address-list")) {
      if (hostname.startsWith("<") && hostname.endsWith(">")) {
        String name = hostname.substring(1, hostname.length() - 1);

        hostnames.addAll(HostnameUtil.getHostnames(name, true, false));

        if (name.equals("localhost")) {
          // Make sure "localhost" appears in whatever hostname list we end up with for
          // "<localhost>".
          // On Windows `HostnameUtil.getHostnames` tends not to return "localhost", just
          // "127.0.0.1".
          hostnames.add("localhost");
        }
      } else {
        hostnames.add(hostname);
      }
    }

    return hostnames;
  }

  private Set<String> getCertificateHostnames(Config config) {
    Set<String> hostnames = new LinkedHashSet<>();

    for (String hostname : config.getStringList("certificate-hostname-list")) {
      if (hostname.startsWith("<") && hostname.endsWith(">")) {
        hostnames.addAll(
            HostnameUtil.getHostnames(hostname.substring(1, hostname.length() - 1), true, false));
      } else {
        hostnames.add(hostname);
      }
    }

    return hostnames;
  }

  private static UUID readOrCreateApplicationUuid(Path dataDirPath) {
    Path uuidPath = dataDirPath.resolve(".uuid");

    if (uuidPath.toFile().exists()) {
      try {
        return UUID.fromString(Files.readString(uuidPath));
      } catch (IllegalArgumentException | IOException e) {
        return createApplicationUuidFile(uuidPath);
      }
    } else {
      return createApplicationUuidFile(uuidPath);
    }
  }

  private static UUID createApplicationUuidFile(Path uuidPath) {
    UUID uuid = UUID.randomUUID();
    try {
      Files.writeString(
          uuidPath,
          uuid.toString(),
          StandardOpenOption.CREATE,
          StandardOpenOption.TRUNCATE_EXISTING);
    } catch (IOException ex) {
      throw new RuntimeException("failed to create application UUID", ex);
    }
    return uuid;
  }

  private static class DemoRoleMapper implements RoleMapper {

    public static final NodeId ROLE_SITE_A_READ = NodeId.parse("ns=1;s=SiteA_Read");
    public static final NodeId ROLE_SITE_A_WRITE = NodeId.parse("ns=1;s=SiteA_Write");
    public static final NodeId ROLE_SITE_B_READ = NodeId.parse("ns=1;s=SiteB_Read");
    public static final NodeId ROLE_SITE_B_WRITE = NodeId.parse("ns=1;s=SiteB_Write");
    public static final NodeId ROLE_SITE_ADMIN = NodeId.parse("ns=1;s=SiteAdmin");

    @Override
    public List<NodeId> getRoleIds(Identity identity) {
      if (identity instanceof AnonymousIdentity) {
        return List.of(NodeIds.WellKnownRole_Anonymous);
      } else if (identity instanceof UsernameIdentity ui) {
        return switch (ui.getUsername()) {
          case "User" -> List.of(NodeIds.WellKnownRole_AuthenticatedUser);

          case "UserA" -> List.of(ROLE_SITE_A_READ, ROLE_SITE_A_WRITE);

          case "UserB" -> List.of(ROLE_SITE_B_READ, ROLE_SITE_B_WRITE);

          case "SiteAdmin" -> List.of(ROLE_SITE_ADMIN);

          case "SecurityAdmin" -> List.of(NodeIds.WellKnownRole_SecurityAdmin);

          case null, default -> List.of();
        };
      } else {
        return Collections.emptyList();
      }
    }
  }

  // region Bootstrap

  public static void main(String[] ignoredArgs) throws Exception {
    // start running this static initializer ASAP, it measurably affects startup time.
    new Thread(
            () -> {
              var ignored = NodeIds.Boolean;
            })
        .start();

    // Needed for `SecurityPolicy.Aes256_Sha256_RsaPss`
    Security.addProvider(new BouncyCastleProvider());

    final long startTime = System.nanoTime();

    Path userDirPath = new File(System.getProperty("user.dir")).toPath();

    Path dataDirPath = userDirPath.resolve("data");
    if (!dataDirPath.toFile().exists()) {
      if (!dataDirPath.toFile().mkdir()) {
        throw new RuntimeException("failed to resolve or create data dir: " + dataDirPath);
      }
    }

    File logbackXmlFile = dataDirPath.resolve("logback.xml").toFile();
    if (!logbackXmlFile.exists()) {
      InputStream inputStream =
          OpcUaDemoServer.class.getClassLoader().getResourceAsStream("default-logback.xml");
      assert inputStream != null;

      Files.copy(inputStream, logbackXmlFile.toPath());
    }

    configureLogback(logbackXmlFile);

    // Load configuration
    Path configFilePath = dataDirPath.resolve("server.conf");

    Config config = loadConfiguration(configFilePath);

    var server = new OpcUaDemoServer(dataDirPath, config);
    server.startup();

    long startupDuration =
        TimeUnit.MILLISECONDS.convert(System.nanoTime() - startTime, TimeUnit.NANOSECONDS);

    String version = readSoftwareVersion().map("v%s"::formatted).orElse("(dev version)");

    Logger logger = LoggerFactory.getLogger(OpcUaDemoServer.class);
    logger.info("Eclipse Milo OPC UA Demo Server {} started in {}ms", version, startupDuration);
    logger.info("user dir: {}", userDirPath);
    logger.info("data dir: {}", dataDirPath);
    logger.info("config file: {}", configFilePath);
    logger.info("security dir: {}", dataDirPath.resolve("security"));
    logger.info("security pki dir: {}", dataDirPath.resolve("security").resolve("pki"));

    waitForShutdownHook(server);
  }

  /**
   * Loads user overrides with independent classpath defaults and resolves environment
   * substitutions.
   *
   * @param configFilePath the configuration file to create on first use or read.
   * @return the resolved configuration.
   * @throws IOException if the default file cannot be copied, or if the path exists but is not a
   *     regular, readable file or cannot be read.
   */
  public static Config loadConfiguration(Path configFilePath) throws IOException {
    // Don't follow links here: a dangling symlink must fail the check below, not be overwritten.
    if (Files.notExists(configFilePath, LinkOption.NOFOLLOW_LINKS)) {
      try (InputStream defaults =
          OpcUaDemoServer.class.getClassLoader().getResourceAsStream("default-server.conf")) {
        if (defaults == null) throw new IOException("Missing default-server.conf");
        Files.copy(defaults, configFilePath);
      }
    }

    checkConfigFile(configFilePath);

    // By default, ConfigFactory.parseFile treats a file it cannot read as an empty config, which
    // would silently start the server on the built-in defaults.
    ConfigParseOptions parseOptions = ConfigParseOptions.defaults().setAllowMissing(false);

    try {
      return ConfigFactory.parseFile(configFilePath.toFile(), parseOptions)
          .withFallback(ConfigFactory.parseResources("default-server.conf"))
          .resolve();
    } catch (ConfigException.IO e) {
      // An I/O failure carries no configuration values, so its cause is safe to attach.
      throw new IOException("Unable to read %s".formatted(configFilePath), e.getCause());
    } catch (ConfigException e) {
      // HOCON diagnostics may render identity values. Do not attach the original exception.
      throw new IllegalArgumentException(
          "Unable to load server.conf; check syntax and required substitutions, including gds.registration.identity.password");
    }
  }

  /**
   * Checks that the configuration path is a regular, readable file, following symlinks.
   *
   * @param configFilePath the configuration file path to check.
   * @throws IOException if the path is a directory, not a regular file, or not readable.
   */
  private static void checkConfigFile(Path configFilePath) throws IOException {
    if (Files.isDirectory(configFilePath)) {
      throw new IOException(
          ("%s is a directory, not a file. If Docker created it because the host path of a bind"
                  + " mount did not exist, remove it and mount an existing file.")
              .formatted(configFilePath));
    }
    if (!Files.isRegularFile(configFilePath)) {
      throw new IOException(
          "%s is not a regular file, or is a symlink to a missing target."
              .formatted(configFilePath));
    }
    if (!Files.isReadable(configFilePath)) {
      throw new IOException("%s is not readable.".formatted(configFilePath));
    }
  }

  private static void waitForShutdownHook(OpcUaDemoServer server) throws InterruptedException {
    var shutdownLatch = new CountDownLatch(1);
    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(() -> {
              System.out.println("Shutting down server...");
              try {
                server.shutdown();
              } finally {
                shutdownLatch.countDown();
              }
            }));
    shutdownLatch.await();
  }

  private static void configureLogback(File logbackXmlFile) {
    var context = (LoggerContext) LoggerFactory.getILoggerFactory();

    try {
      var configurator = new JoranConfigurator();
      configurator.setContext(context);
      context.reset();

      configurator.doConfigure(logbackXmlFile);
    } catch (Exception e) {
      System.err.println("Error configuring logback: " + e.getMessage());
      throw new RuntimeException(e);
    }

    new StatusPrinter2().printInCaseOfErrorsOrWarnings(context);
  }

  // endregion

}
