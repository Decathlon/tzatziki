package com.decathlon.tzatziki.config;

import com.decathlon.tzatziki.utils.Lane;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;

import java.net.URI;
import java.net.http.HttpRequest;

/**
 * Tells the MCP server which scenario is calling it, for its tools to get the mocks and the data of that scenario when the
 * scenarios are executed in parallel. Does nothing otherwise.
 */
public class LaneRequestCustomizer implements McpSyncHttpClientRequestCustomizer {

    @Override
    public void customize(HttpRequest.Builder request, String method, URI endpoint, String body, McpTransportContext context) {
        // called from the threads of the client, but there is only one scenario using MCP at a time
        int lane = Lane.sharedResourcesOwner();
        if (lane != Lane.NONE) {
            request.setHeader(Lane.HEADER, String.valueOf(lane));
        }
    }
}
