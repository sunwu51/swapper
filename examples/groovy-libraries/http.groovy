import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

def request() {
    def attributes = RequestContextHolder.getRequestAttributes()
    if (!(attributes instanceof ServletRequestAttributes)) return null
    def req = attributes.request
    return [method: req.method, uri: req.requestURI]
}
