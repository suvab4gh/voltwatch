package com.voltwatch.common;

import java.util.List;

public record ErrorResponse(int status, String error, List<String> details) {
}
