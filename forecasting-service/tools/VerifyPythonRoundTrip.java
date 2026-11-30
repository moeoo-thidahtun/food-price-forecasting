import com.thida.foodpriceforecasting.dto.ForecastPreparationRequest;
import com.thida.foodpriceforecasting.dto.ForecastResponse;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;

/** Verifies Python wire output remains readable and equal to the Java records. */
public class VerifyPythonRoundTrip {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException(
                    "Usage: VerifyPythonRoundTrip <fixtures-directory> "
                            + "<python-roundtrip-directory>"
            );
        }

        var mapper = JsonMapper.builder()
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();

        Path fixtures = Path.of(args[0]);
        Path pythonOutput = Path.of(args[1]);

        var originalRequest = mapper.readValue(
                Files.readString(
                        fixtures.resolve("step2-prepared-request.json")
                ),
                ForecastPreparationRequest.class
        );

        var pythonRequest = mapper.readValue(
                Files.readString(
                        pythonOutput.resolve("python-request.json")
                ),
                ForecastPreparationRequest.class
        );

        if (!originalRequest.equals(pythonRequest)) {
            throw new AssertionError(
                    "Prepared request changed during the Python round trip"
            );
        }

        var originalResponse = mapper.readValue(
                Files.readString(
                        fixtures.resolve("java-failed-response.json")
                ),
                ForecastResponse.class
        );

        var pythonResponse = mapper.readValue(
                Files.readString(
                        pythonOutput.resolve("python-failed-response.json")
                ),
                ForecastResponse.class
        );

        if (!originalResponse.equals(pythonResponse)) {
            throw new AssertionError(
                    "Failed response changed during the Python round trip"
            );
        }

        System.out.println(
                "PASS: Java -> Python -> Java record equality "
                        + "for prepared request and failed response."
        );
    }
}
