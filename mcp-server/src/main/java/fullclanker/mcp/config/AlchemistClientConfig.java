package fullclanker.mcp.config;

import io.micrometer.common.KeyValue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.observation.ClientRequestObservationContext;
import org.springframework.http.client.observation.DefaultClientRequestObservationConvention;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
public class AlchemistClientConfig {

	/** No retries: the JDK's HTTP client would try to connect twice, and send a GET again if the connection drops. It reads these once, at the process's first request. */
	static {
		System.setProperty("jdk.httpclient.disableRetryConnect", "true");
		System.setProperty("jdk.httpclient.redirects.retrylimit", "1");
	}

	/** RestClient for the tools; its read timeout covers the slowest new pair. */
	@Bean
	public RestClient alchemistClient(RestClient.Builder builder, ClientHttpRequestFactoryBuilder<?> factoryBuilder,
			HttpClientSettings settings, @Value("${alchemist-service.url}") String url,
			@Value("${alchemist-service.read-timeout}") Duration readTimeout) {
		return client(builder, factoryBuilder, settings, url, readTimeout);
	}

	/** RestClient for the login check, which gives up much sooner. */
	@Bean
	public RestClient alchemistLoginClient(RestClient.Builder builder, ClientHttpRequestFactoryBuilder<?> factoryBuilder,
			HttpClientSettings settings, @Value("${alchemist-service.url}") String url,
			@Value("${alchemist-service.login-timeout}") Duration loginTimeout) {
		return client(builder, factoryBuilder, settings, url, loginTimeout);
	}

	private static RestClient client(RestClient.Builder builder, ClientHttpRequestFactoryBuilder<?> factoryBuilder,
			HttpClientSettings settings, String url, Duration readTimeout) {
		return builder.baseUrl(UrlCheck.checkedUrl("ALCHEMIST_URL (alchemist-service.url)", "http://localhost:2500", url))
				.requestFactory(factoryBuilder.build(settings.withReadTimeout(readTimeout)))
				.observationConvention(new NoQueryConvention())
				.build();
	}

	/** Keeps the query string, which can hold search text, out of spans and metrics. */
	private static class NoQueryConvention extends DefaultClientRequestObservationConvention {

		@Override
		protected KeyValue uri(ClientRequestObservationContext context) {
			return withoutQuery(super.uri(context));
		}

		@Override
		protected KeyValue requestUri(ClientRequestObservationContext context) {
			return withoutQuery(super.requestUri(context));
		}

		private static KeyValue withoutQuery(KeyValue url) {
			return KeyValue.of(url.getKey(), url.getValue().split("\\?", 2)[0]);
		}

	}

}
