package com.carpool;

/** An error that maps directly to an HTTP status code and a JSON {"error": "..."} body. */
public class ApiException extends RuntimeException {
    public final int status;

    public ApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public static ApiException bad(String m)          { return new ApiException(400, m); }
    public static ApiException unauthorized(String m) { return new ApiException(401, m); }
    public static ApiException forbidden(String m)    { return new ApiException(403, m); }
    public static ApiException notFound(String m)     { return new ApiException(404, m); }
    public static ApiException conflict(String m)     { return new ApiException(409, m); }
}
