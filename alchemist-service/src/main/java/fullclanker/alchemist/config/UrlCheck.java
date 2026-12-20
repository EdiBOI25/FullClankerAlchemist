package fullclanker.alchemist.config;

import java.net.URI;
import java.net.URISyntaxException;

final class UrlCheck {

	private UrlCheck() {
	}

	/** Stops startup unless the URL is an absolute http(s) URL with a host. */
	static String checkedUrl(String setting, String example, String url) {
		String hint = setting + " must look like " + example + ", got '" + url + "'";
		URI uri;
		try {
			uri = new URI(url);
		} catch (URISyntaxException e) {
			throw new IllegalStateException(hint, e);
		}
		if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null) {
			throw new IllegalStateException(hint);
		}
		return url;
	}

}
