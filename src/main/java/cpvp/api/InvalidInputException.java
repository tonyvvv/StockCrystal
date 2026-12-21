package cpvp.api;

/** The request was malformed or outside supported bounds. {@code path} points at the offending field. */
public final class InvalidInputException extends Exception {
    public final String code, path;

    public InvalidInputException(String code, String path, String message) {
        super(path.isEmpty() ? message : path + ": " + message);
        this.code = code;
        this.path = path;
    }
}
