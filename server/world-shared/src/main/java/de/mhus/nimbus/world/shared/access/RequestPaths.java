package de.mhus.nimbus.world.shared.access;

import jakarta.servlet.http.HttpServletRequest;
import lombok.experimental.UtilityClass;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.PathContainer.PathSegment;

/**
 * The path of a request as the mapping of the controllers reads it. Everything that decides about access by the path
 * uses this one, so both always speak about the same endpoint.
 */
@UtilityClass
public class RequestPaths {

    /**
     * @param request the HTTP request
     * @return path with decoded segments and without path parameters, a slash inside a segment stays encoded
     */
    public static String of(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return "";
        }
        StringBuilder path = new StringBuilder();
        for (PathContainer.Element element : PathContainer.parsePath(uri).elements()) {
            path.append(
                    element instanceof PathSegment segment
                            ? segment.valueToMatch().replace("/", "%2F")
                            : element.value());
        }
        return path.toString();
    }
}
