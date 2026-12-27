package dev.promptgate;

import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/benchmarks")
public class BenchmarkController {
    private final RunRepository history;

    public BenchmarkController(RunRepository history) {
        this.history = history;
    }

    public record Request(List<BenchmarkReport.Selection> runs) {}

    @PostMapping(consumes = "application/json")
    public ResponseEntity<?> compare(@RequestBody Request request, @RequestParam(required = false) String format) {
        try {
            var report = BenchmarkReport.build(request.runs(), history);
            var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
            if (format == null) return response.body(report);
            return switch (format) {
                case "json" -> download(response, "json", "application/json").body(report);
                case "csv" -> download(response, "csv", "text/csv;charset=UTF-8").body(BenchmarkExport.csv(report));
                case "markdown" -> download(response, "md", "text/markdown;charset=UTF-8").body(BenchmarkExport.markdown(report));
                default -> throw new IllegalArgumentException("Choose json, csv or markdown.");
            };
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, invalid.getMessage());
        } catch (NoSuchElementException missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "A saved run is unavailable. Refresh the list.");
        } catch (BenchmarkReport.Incompatible incompatible) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Choose runs from the same suite version with matching scenarios.");
        } catch (DataAccessException | TransactionException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Run history is unavailable.");
        }
    }

    private ResponseEntity.BodyBuilder download(ResponseEntity.BodyBuilder response, String suffix, String type) {
        return response.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=promptgate-benchmark." + suffix)
                .contentType(MediaType.parseMediaType(type));
    }
}
