package fullclanker.mcp;

import brave.handler.MutableSpan;
import brave.handler.SpanHandler;
import brave.propagation.TraceContext;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Keeps each finished span as JSON, with every tag and the error. A test adds it with {@code @Import}. */
public class SpanRecorder extends SpanHandler {

	private final List<String> finished = new CopyOnWriteArrayList<>();

	@Override
	public boolean end(TraceContext context, MutableSpan span, Cause cause) {
		finished.add(span.toString());
		return true;
	}

	public List<String> finished() {
		return finished;
	}

	public void clear() {
		finished.clear();
	}

}
