package world;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.*;

class StudyTest {
    @Test void boundsAreOrientationIndependent() {
        assertThat(Study.fits(300,100)).isTrue();
        assertThat(Study.fits(100,300)).isTrue();
        assertThat(Study.fits(301,100)).isFalse();
        assertThat(Study.fits(100,301)).isFalse();
        assertThat(Study.fits(0,1)).isFalse();
        assertThat(Study.fits(4001,3000)).isFalse();
        assertThat(Study.fits(Integer.MAX_VALUE,Integer.MAX_VALUE)).isFalse();
    }

    @Test void noGrantMeansNoSessionOrMediaAccess() throws Exception {
        var gallery = new Study(new ObjectMapper(), "");
        var request = new MockHttpServletRequest();
        assertThat(gallery.status(request)).containsEntry("available",false);
        assertThatThrownBy(() -> gallery.unlock(new Study.Ticket(""), request)).isInstanceOf(Problem.class);
        assertThatThrownBy(() -> gallery.image(request, 1, "original")).isInstanceOf(Problem.class);
        assertThatThrownBy(() -> gallery.pieces(request)).isInstanceOf(Problem.class);
        assertThat(request.getSession(false)).isNull();
    }
}
