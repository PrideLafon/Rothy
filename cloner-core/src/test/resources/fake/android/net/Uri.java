package android.net;

/** Test double: keeps the string it was parsed from. */
public class Uri {
    private final String s;

    private Uri(String s) {
        this.s = s;
    }

    public static Uri parse(String s) {
        return new Uri(s);
    }

    @Override
    public String toString() {
        return s;
    }

    /** Test double for {@code Uri.Builder}. */
    public static final class Builder {
        private String authority;

        public Builder authority(String a) {
            authority = a;
            return this;
        }

        public Uri build() {
            return new Uri("content://" + authority);
        }
    }
}
