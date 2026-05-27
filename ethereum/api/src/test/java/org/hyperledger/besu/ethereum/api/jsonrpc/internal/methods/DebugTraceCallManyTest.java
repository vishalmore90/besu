/*
 * Copyright contributors to Hyperledger Besu.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package org.hyperledger.besu.ethereum.api.jsonrpc.internal.methods;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.hyperledger.besu.datatypes.Address;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.JsonRpcRequest;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.JsonRpcRequestContext;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.JsonRpcErrorResponse;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.JsonRpcResponse;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.RpcErrorType;
import org.hyperledger.besu.ethereum.api.query.BlockchainQueries;
import org.hyperledger.besu.ethereum.core.BlockHeader;
import org.hyperledger.besu.ethereum.mainnet.ProtocolSchedule;
import org.hyperledger.besu.ethereum.transaction.CallParameter;
import org.hyperledger.besu.ethereum.transaction.TransactionSimulator;
import org.hyperledger.besu.plugin.services.worldstate.MutableWorldState;

import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

public class DebugTraceCallManyTest {

  private final BlockchainQueries blockchainQueries =
      mock(BlockchainQueries.class, Answers.RETURNS_DEEP_STUBS);
  private final BlockHeader blockHeader = mock(BlockHeader.class, Answers.RETURNS_DEEP_STUBS);
  private final MutableWorldState mutableWorldState = mock(MutableWorldState.class);
  private final ProtocolSchedule protocolSchedule =
      mock(ProtocolSchedule.class, Answers.RETURNS_DEEP_STUBS);
  private final TransactionSimulator transactionSimulator = mock(TransactionSimulator.class);
  private final DebugTraceCallMany debugTraceCallMany =
      new DebugTraceCallMany(blockchainQueries, protocolSchedule, transactionSimulator);
  private final ObjectMapper mapper = new ObjectMapper();

  @BeforeEach
  public void setup() {
    when(blockchainQueries.getBlockHeaderByNumber(any(Long.class)))
        .thenReturn(Optional.of(blockHeader));
    when(blockchainQueries.getBlockchain().getChainHeadBlock().getHeader())
        .thenReturn(blockHeader);
  }

  @Test
  public void testGetName() {
    assertThat(debugTraceCallMany.getName()).isEqualTo("debug_traceCallMany");
  }

  @Test
  public void testInvalidParamCount() {
    final JsonRpcRequest request = new JsonRpcRequest("2.0", "debug_traceCallMany", new Object[] {});
    final JsonRpcRequestContext requestContext = new JsonRpcRequestContext(request);

    final JsonRpcResponse response = (JsonRpcResponse) debugTraceCallMany.response(requestContext);

    assertThat(response).isInstanceOf(JsonRpcErrorResponse.class);
    assertThat(((JsonRpcErrorResponse) response).getError().getCode())
        .isEqualTo(RpcErrorType.INVALID_PARAM_COUNT.getCode());
  }

  @Test
  public void testMissingBlockHeader() {
    when(blockchainQueries.getBlockHeaderByNumber(any(Long.class))).thenReturn(Optional.empty());

    final CallParameter callParam =
        new CallParameter(
            Address.fromHexString("0x1234567890abcdef"),
            Address.fromHexString("0xfedcba0987654321"),
            0,
            0L,
            null,
            null,
            null);

    final JsonRpcRequest request =
        new JsonRpcRequest(
            "2.0",
            "debug_traceCallMany",
            new Object[] {new CallParameter[] {callParam}, "latest"});
    final JsonRpcRequestContext requestContext = new JsonRpcRequestContext(request);

    final JsonRpcResponse response = (JsonRpcResponse) debugTraceCallMany.response(requestContext);

    assertThat(response).isInstanceOf(JsonRpcErrorResponse.class);
    assertThat(((JsonRpcErrorResponse) response).getError().getCode())
        .isEqualTo(RpcErrorType.BLOCK_NOT_FOUND.getCode());
  }
}
