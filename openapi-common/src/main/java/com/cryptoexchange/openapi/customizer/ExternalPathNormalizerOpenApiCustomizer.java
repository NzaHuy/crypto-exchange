package com.cryptoexchange.openapi.customizer;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springdoc.core.customizers.OpenApiCustomizer;

/**
 * Normalizes External OpenAPI paths to the service's canonical API Gateway prefix at the HTTP
 * method level, deduplicating dual-mapped stripped aliases while preserving stripped-only methods
 * sharing the same path, restoring clean operation IDs, and sorting paths deterministically.
 */
public class ExternalPathNormalizerOpenApiCustomizer implements OpenApiCustomizer {

    private static final Pattern DEDUP_SUFFIX_PATTERN = Pattern.compile("^(.+)_\\d+$");

    private final String gatewayPrefix;

    public ExternalPathNormalizerOpenApiCustomizer(String gatewayPrefix) {
        this.gatewayPrefix = gatewayPrefix;
    }

    @Override
    public void customise(OpenAPI openApi) {
        Paths existingPaths = openApi.getPaths();
        if (existingPaths == null || existingPaths.isEmpty()) {
            return;
        }

        Map<String, PathItem> canonicalPaths = new TreeMap<>();
        Map<Operation, String> preferredOperationIds = new IdentityHashMap<>();

        // First pass: register already-canonical paths so they take precedence over stripped
        // aliases.
        for (Map.Entry<String, PathItem> entry : existingPaths.entrySet()) {
            String path = entry.getKey();
            if (isCanonicalPath(path)) {
                canonicalPaths.put(path, entry.getValue());
            }
        }

        // Second pass: merge stripped paths at the HTTP-method level.
        for (Map.Entry<String, PathItem> entry : existingPaths.entrySet()) {
            String path = entry.getKey();
            if (isCanonicalPath(path)) {
                continue;
            }
            String canonicalPath = toCanonicalPath(path);
            PathItem targetItem =
                    canonicalPaths.computeIfAbsent(canonicalPath, k -> new PathItem());
            mergePathItem(targetItem, entry.getValue(), preferredOperationIds);
        }

        restoreCleanOperationIds(canonicalPaths, preferredOperationIds);

        Paths sortedPaths = new Paths();
        canonicalPaths.forEach(sortedPaths::addPathItem);
        openApi.setPaths(sortedPaths);
    }

    private boolean isCanonicalPath(String path) {
        return path.equals(gatewayPrefix) || path.startsWith(gatewayPrefix + "/");
    }

    private String toCanonicalPath(String strippedPath) {
        if ("/".equals(strippedPath) || strippedPath.isEmpty()) {
            return gatewayPrefix;
        }
        if (strippedPath.startsWith("/")) {
            return gatewayPrefix + strippedPath;
        }
        return gatewayPrefix + "/" + strippedPath;
    }

    private void mergePathItem(
            PathItem target, PathItem source, Map<Operation, String> preferredOperationIds) {
        if (target.getSummary() == null && source.getSummary() != null) {
            target.setSummary(source.getSummary());
        }
        if (target.getDescription() == null && source.getDescription() != null) {
            target.setDescription(source.getDescription());
        }
        if (target.getParameters() == null && source.getParameters() != null) {
            target.setParameters(source.getParameters());
        }
        if (target.getServers() == null && source.getServers() != null) {
            target.setServers(source.getServers());
        }
        Map<PathItem.HttpMethod, Operation> sourceOps = source.readOperationsMap();
        Map<PathItem.HttpMethod, Operation> targetOps = target.readOperationsMap();
        for (Map.Entry<PathItem.HttpMethod, Operation> opEntry : sourceOps.entrySet()) {
            PathItem.HttpMethod method = opEntry.getKey();
            Operation sourceOp = opEntry.getValue();
            Operation existingOp = targetOps.get(method);
            if (existingOp == null) {
                target.operation(method, sourceOp);
            } else if (shouldRestoreOperationId(
                    existingOp.getOperationId(), sourceOp.getOperationId())) {
                preferredOperationIds.put(existingOp, sourceOp.getOperationId());
            }
        }
    }

    private boolean shouldRestoreOperationId(String canonicalId, String aliasId) {
        if (canonicalId == null || aliasId == null) {
            return false;
        }
        Matcher matcher = DEDUP_SUFFIX_PATTERN.matcher(canonicalId);
        return matcher.matches() && matcher.group(1).equals(aliasId);
    }

    private void restoreCleanOperationIds(
            Map<String, PathItem> canonicalPaths, Map<Operation, String> preferredOperationIds) {
        if (preferredOperationIds.isEmpty()) {
            return;
        }
        Set<String> usedIds = new HashSet<>();
        for (PathItem item : canonicalPaths.values()) {
            for (Operation op : item.readOperations()) {
                if (op.getOperationId() != null) {
                    usedIds.add(op.getOperationId());
                }
            }
        }
        for (PathItem item : canonicalPaths.values()) {
            for (Operation op : item.readOperations()) {
                String candidateId = preferredOperationIds.get(op);
                if (candidateId != null && !usedIds.contains(candidateId)) {
                    usedIds.remove(op.getOperationId());
                    op.setOperationId(candidateId);
                    usedIds.add(candidateId);
                }
            }
        }
    }
}
