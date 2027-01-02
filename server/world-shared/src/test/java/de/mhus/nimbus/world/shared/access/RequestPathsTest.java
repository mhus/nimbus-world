package de.mhus.nimbus.world.shared.access;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.server.PathContainer;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.pattern.PathPatternParser;

class RequestPathsTest {

    @ParameterizedTest
    @CsvSource({
        "/control/worlds/ymir:Mist/x, /control/worlds/ymir:Mist/x",
        "/control/worlds/ymir%3AMist/x, /control/worlds/ymir:Mist/x",
        "/control/%77orlds/a, /control/worlds/a",
        "/control/worlds;v=1/a;b, /control/worlds/a",
        "/control/a%2Fb, /control/a%2Fb",
        "//control/a/, //control/a/",
        "/, /"
    })
    void readsThePath(String uri, String expected) {
        assertThat(path(uri)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"/one/two", "/one/%74wo", "/one;x/two;y=z", "//one/two", "/one/./two", "/x/../one/two", "/one%2Ftwo"})
    void agreesWithTheMappingOfControllers(String uri) {
        boolean mapped = PathPatternParser.defaultInstance.parse("/one/two").matches(PathContainer.parsePath(uri));

        assertThat(path(uri).equals("/one/two")).isEqualTo(mapped);
    }

    @Test
    void withoutUri() {
        assertThat(path(null)).isEmpty();
    }

    private static String path(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        return RequestPaths.of(request);
    }
}
