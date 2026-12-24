package com.digitalpetri.opcua.uanodeset.namespace;

import static org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.Unsigned.ubyte;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.eclipse.milo.opcua.sdk.client.OpcUaClient;
import org.eclipse.milo.opcua.sdk.server.EndpointConfig;
import org.eclipse.milo.opcua.sdk.server.OpcUaServer;
import org.eclipse.milo.opcua.sdk.server.OpcUaServerConfig;
import org.eclipse.milo.opcua.sdk.server.nodes.UaNode;
import org.eclipse.milo.opcua.sdk.server.nodes.UaVariableNode;
import org.eclipse.milo.opcua.stack.core.StatusCodes;
import org.eclipse.milo.opcua.stack.core.encoding.EncodingContext;
import org.eclipse.milo.opcua.stack.core.security.DefaultCertificateManager;
import org.eclipse.milo.opcua.stack.core.security.MemoryCertificateQuarantine;
import org.eclipse.milo.opcua.stack.core.types.builtin.DataValue;
import org.eclipse.milo.opcua.stack.core.types.builtin.NodeId;
import org.eclipse.milo.opcua.stack.core.types.builtin.StatusCode;
import org.eclipse.milo.opcua.stack.core.types.builtin.Variant;
import org.eclipse.milo.opcua.stack.core.types.builtin.unsigned.UByte;
import org.eclipse.milo.opcua.stack.core.types.enumerated.TimestampsToReturn;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransport;
import org.eclipse.milo.opcua.stack.transport.server.tcp.OpcTcpServerTransportConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Writes to loaded Variables with a client, because the server decides who may write. */
class NodeSetNodeLoaderAccessLevelTest {

  private static OpcUaServer server;
  private static OpcUaClient client;
  private static TestNamespace namespace;

  @BeforeAll
  static void connect() throws Exception {
    InetAddress loopback = InetAddress.getLoopbackAddress();
    int port;
    try (var socket = new ServerSocket(0, 1, loopback)) {
      port = socket.getLocalPort();
    }

    EndpointConfig endpoint =
        EndpointConfig.newBuilder()
            .setBindAddress(loopback.getHostAddress())
            .setHostname(loopback.getHostAddress())
            .setBindPort(port)
            .addTokenPolicy(OpcUaServerConfig.USER_TOKEN_POLICY_ANONYMOUS)
            .build();
    server =
        new OpcUaServer(
            OpcUaServerConfig.builder()
                .setCertificateManager(
                    new DefaultCertificateManager(new MemoryCertificateQuarantine()))
                .setEndpoints(Set.of(endpoint))
                .build(),
            profile -> new OpcTcpServerTransport(OpcTcpServerTransportConfig.newBuilder().build()));
    namespace = new TestNamespace(server);
    namespace.startup();
    server.startup().get();

    client = OpcUaClient.create(endpoint.getEndpointUrl());
    client.connect();
  }

  @AfterAll
  static void disconnect() throws Exception {
    if (client != null) {
      client.disconnect();
    }
    if (namespace != null) {
      namespace.shutdown();
    }
    if (server != null) {
      server.shutdown().get();
    }
  }

  // OPC 10000-6 F.8 says that UserAccessLevel is not used. Its default in the schema is read-only,
  // which must not take away what AccessLevel allows.
  @ParameterizedTest(name = "{1}")
  @CsvSource({"2000, Writable", "2001, WritableSetpoint", "2002, WritableWithUserAccessLevel"})
  void clientCanWriteWhatAccessLevelAllows(int id, String name) throws Exception {
    NodeId nodeId = new NodeId(namespace.getNamespaceIndex(), id);

    assertEquals(ubyte(3), userAccessLevel(nodeId));
    assertEquals(StatusCode.GOOD, write(nodeId));
    assertEquals(
        false, client.readValue(0.0, TimestampsToReturn.Neither, nodeId).getValue().getValue());
  }

  // The file limits which users can write, so AccessLevel does not hold for all of them.
  @ParameterizedTest(name = "{1}")
  @CsvSource({"2004, WritableForSomeRoles", "2005, SetpointForSomeRoles"})
  void variableWithRolePermissionsKeepsTheUserAccessLevelOfTheFile(int id, String name)
      throws Exception {
    NodeId nodeId = new NodeId(namespace.getNamespaceIndex(), id);

    assertEquals(ubyte(1), userAccessLevel(nodeId));
    assertEquals(new StatusCode(StatusCodes.Bad_UserAccessDenied), write(nodeId));
  }

  @Test
  void clientCannotWriteToAReadOnlyVariable() throws Exception {
    NodeId nodeId = new NodeId(namespace.getNamespaceIndex(), 2003);

    assertEquals(new StatusCode(StatusCodes.Bad_UserAccessDenied), write(nodeId));
  }

  private static UByte userAccessLevel(NodeId nodeId) {
    UaNode node = server.getAddressSpaceManager().getManagedNode(nodeId).orElseThrow();
    return ((UaVariableNode) node).getUserAccessLevel();
  }

  private static StatusCode write(NodeId nodeId) throws Exception {
    return client
        .writeValues(List.of(nodeId), List.of(DataValue.valueOnly(new Variant(false))))
        .get(0);
  }

  private static final class TestNamespace extends NodeSetNamespace {

    private TestNamespace(OpcUaServer server) {
      super(server, "urn:uanodeset:test:access-levels");
    }

    @Override
    protected EncodingContext getEncodingContext() {
      return getServer().getStaticEncodingContext();
    }

    @Override
    protected List<InputStream> getNodeSetInputStreams() {
      return List.of(
          Objects.requireNonNull(
              NodeSetNodeLoaderAccessLevelTest.class.getResourceAsStream(
                  "/AccessLevels.NodeSet2.xml")));
    }
  }
}
