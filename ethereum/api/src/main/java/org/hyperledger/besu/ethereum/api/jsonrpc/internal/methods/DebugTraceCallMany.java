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

import static org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.RpcErrorType.BLOCK_NOT_FOUND;
import static org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.RpcErrorType.INTERNAL_ERROR;

import org.hyperledger.besu.ethereum.api.jsonrpc.RpcMethod;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.JsonRpcRequestContext;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.exception.InvalidJsonRpcParameters;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.parameters.BlockParameter;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.parameters.DebugTraceCallManyParameter;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.parameters.JsonRpcParameter.JsonRpcParameterException;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.parameters.TransactionTraceParams;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.processor.TransactionTrace;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.JsonRpcErrorResponse;
import org.hyperledger.besu.ethereum.api.jsonrpc.internal.response.RpcErrorType;
import org.hyperledger.besu.ethereum.api.query.BlockchainQueries;
import org.hyperledger.besu.ethereum.core.BlockHeader;
import org.hyperledger.besu.ethereum.debug.TraceOptions;
import org.hyperledger.besu.ethereum.mainnet.ImmutableTransactionValidationParams;
import org.hyperledger.besu.ethereum.mainnet.ProtocolSchedule;
import org.hyperledger.besu.ethereum.mainnet.ProtocolSpec;
import org.hyperledger.besu.ethereum.mainnet.TransactionValidationParams;
import org.hyperledger.besu.ethereum.transaction.CallParameter;
import org.hyperledger.besu.ethereum.transaction.TransactionSimulator;
import org.hyperledger.besu.ethereum.transaction.TransactionSimulatorResult;
import org.hyperledger.besu.ethereum.vm.DebugOperationTracer;
import org.hyperledger.besu.evm.worldstate.WorldUpdater;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DebugTraceCallMany extends DebugTraceCall implements JsonRpcMethod {
  private static final Logger LOG = LoggerFactory.getLogger(DebugTraceCallMany.class);
  private static final TransactionValidationParams TRANSACTION_VALIDATION_PARAMS =
      ImmutableTransactionValidationParams.builder()
          .from(TransactionValidationParams.transactionSimulator())
          .isAllowFutureNonce(true)
          .isAllowExceedingBalance(true)
          .allowUnderpriced(true)
          .build();

  public DebugTraceCallMany(
      final BlockchainQueries blockchainQueries,
      final ProtocolSchedule protocolSchedule,
      final TransactionSimulator transactionSimulator) {
    super(blockchainQueries, protocolSchedule, transactionSimulator);
  }

  @Override
  public String getName() {
    return RpcMethod.DEBUG_TRACE_CALL_MANY.getMethodName();
  }

  @Override
  protected BlockParameter blockParameter(final JsonRpcRequestContext request) {
    final Optional<BlockParameter> maybeBlockParameter;
    try {
      maybeBlockParameter = request.getOptionalParameter(1, BlockParameter.class);
    } catch (JsonRpcParameterException e) {
      throw new InvalidJsonRpcParameters(
          "Invalid block parameter (index 1)", RpcErrorType.INVALID_BLOCK_PARAMS, e);
    }

    return maybeBlockParameter.orElse(BlockParameter.LATEST);
  }

  @Override
  protected Object resultByBlockNumber(
      final JsonRpcRequestContext requestContext, final long blockNumber) {

    if (requestContext.getRequest().getParamLength() != 2) {
      return new JsonRpcErrorResponse(
          requestContext.getRequest().getId(), RpcErrorType.INVALID_PARAM_COUNT);
    }

    final DebugTraceCallManyParameter[] callParameters;
    try {
      callParameters =
          requestContext.getRequiredParameter(0, DebugTraceCallManyParameter[].class);
      final String blockNumberString = String.valueOf(blockNumber);
      LOG.atTrace()
          .setMessage("Received RPC rpcName={} debug_traceCallManyParams={} block={}")
          .addArgument(this::getName)
          .addArgument(callParameters)
          .addArgument(blockNumberString)
          .log();
    } catch (final Exception e) {
      LOG.error("Error parsing debug_traceCallMany parameters: {}", e.getLocalizedMessage());
      return new JsonRpcErrorResponse(
          requestContext.getRequest().getId(), RpcErrorType.INVALID_TRACE_CALL_MANY_PARAMS);
    }

    final Optional<BlockHeader> maybeBlockHeader =
        blockchainQueriesSupplier.get().getBlockHeaderByNumber(blockNumber);

    if (maybeBlockHeader.isEmpty()) {
      return new JsonRpcErrorResponse(requestContext.getRequest().getId(), BLOCK_NOT_FOUND);
    }
    final BlockHeader blockHeader = maybeBlockHeader.get();

    final List<JsonNode> traceCallResults = new ArrayList<>();
    final ProtocolSpec protocolSpec = protocolSchedule.getByBlockHeader(blockHeader);

    return getBlockchainQueries()
        .getAndMapWorldState(
            blockHeader.getBlockHash(),
            ws -> {
              final WorldUpdater updater = transactionSimulator.getEffectiveWorldStateUpdater(ws);
              try {
                Arrays.stream(callParameters)
                    .forEachOrdered(
                        param -> {
                          final WorldUpdater localUpdater = updater.updater();
                          final TransactionTraceParams traceParams =
                              param.getTuple().getTransactionTraceParams();
                          final TraceOptions traceOptions =
                              traceParams != null
                                  ? traceParams.traceOptions()
                                  : TraceOptions.DEFAULT;
                          traceCallResults.add(
                              getSingleCallResult(
                                  param.getTuple().getCallParameter(),
                                  traceOptions,
                                  blockHeader,
                                  localUpdater,
                                  protocolSpec));
                          localUpdater.commit();
                        });
              } catch (final TransactionInvalidException e) {
                LOG.error("Invalid transaction simulator result");
                return Optional.of(
                    new JsonRpcErrorResponse(requestContext.getRequest().getId(), INTERNAL_ERROR));
              } catch (final EmptySimulatorResultException e) {
                LOG.error("Empty simulator result");
                return Optional.of(
                    new JsonRpcErrorResponse(requestContext.getRequest().getId(), INTERNAL_ERROR));
              } catch (final Exception e) {
                LOG.error("Error during debug_traceCallMany execution: {}", e.getMessage());
                return Optional.of(
                    new JsonRpcErrorResponse(requestContext.getRequest().getId(), INTERNAL_ERROR));
              }
              return Optional.of(traceCallResults);
            });
  }

  private JsonNode getSingleCallResult(
      final CallParameter callParameter,
      final TraceOptions traceOptions,
      final BlockHeader header,
      final WorldUpdater worldUpdater,
      final ProtocolSpec protocolSpec) {
    final DebugOperationTracer tracer =
        new DebugOperationTracer(traceOptions.opCodeTracerConfig(), false);
    final var miningBeneficiary =
        protocolSchedule
            .getByBlockHeader(header)
            .getMiningBeneficiaryCalculator()
            .calculateBeneficiary(header);
    final Optional<TransactionSimulatorResult> maybeSimulatorResult =
        transactionSimulator.processWithWorldUpdater(
            callParameter,
            Optional.empty(),
            TRANSACTION_VALIDATION_PARAMS,
            tracer,
            header,
            worldUpdater,
            miningBeneficiary,
            Optional.empty());

    LOG.trace("Executing debug_traceCallMany call for transaction {}", callParameter);
    if (maybeSimulatorResult.isEmpty()) {
      throw new EmptySimulatorResultException();
    }
    final TransactionSimulatorResult simulatorResult = maybeSimulatorResult.get();
    if (simulatorResult.isInvalid()) {
      throw new TransactionInvalidException();
    }

    final TransactionTrace transactionTrace =
        new TransactionTrace(
            simulatorResult.transaction(), simulatorResult.result(), tracer.getTraceFrames());

    return DebugTraceTransactionStepFactory.create(traceOptions, protocolSpec)
        .apply(transactionTrace)
        .getResult();
  }

  @Override
  protected TransactionValidationParams buildTransactionValidationParams() {
    return TRANSACTION_VALIDATION_PARAMS;
  }

  private static class TransactionInvalidException extends RuntimeException {
    TransactionInvalidException() {
      super();
    }
  }

  private static class EmptySimulatorResultException extends RuntimeException {
    EmptySimulatorResultException() {
      super();
    }
  }
}
