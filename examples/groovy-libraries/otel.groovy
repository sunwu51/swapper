import io.opentelemetry.api.trace.Span

def traceId() {
    def context = Span.current().spanContext
    return context.valid ? context.traceId : null
}
def current() { Span.current() }
