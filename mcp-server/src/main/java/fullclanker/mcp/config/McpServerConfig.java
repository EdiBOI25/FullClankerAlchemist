package fullclanker.mcp.config;

import fullclanker.mcp.tool.AlchemistTools;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.Map;

@Configuration
public class McpServerConfig {

	/** Hands each tool call the caller's Authorization header and username, which the login has already checked. */
	@Bean
	public McpServerCustomizer<WebMvcStatelessServerTransport.Builder> callerContext() {
		return transport -> transport.contextExtractor(request -> McpTransportContext.create(Map.of(
				AlchemistTools.AUTHORIZATION, request.headers().firstHeader(HttpHeaders.AUTHORIZATION),
				AlchemistTools.USERNAME, request.principal().orElseThrow().getName())));
	}

	/** Registers the tools in place of Spring AI's annotation scanner, which is off, so that every call goes through one wrapper. */
	@Bean
	public List<SyncToolSpecification> toolSpecifications(AlchemistTools tools) {
		return SyncMcpAnnotationProviders.statelessToolSpecifications(List.of(tools)).stream()
				.map(McpServerConfig::acceptingNoArguments)
				.toList();
	}

	/** MCP lets a client leave out the arguments, but {@code @McpTool} methods fail without them. */
	private static SyncToolSpecification acceptingNoArguments(SyncToolSpecification tool) {
		return new SyncToolSpecification(tool.tool(), (context, request) -> tool.callHandler().apply(context,
				request.arguments() != null ? request : new CallToolRequest(request.name(), Map.of(), request.meta())));
	}

}
