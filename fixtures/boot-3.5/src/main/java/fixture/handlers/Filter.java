package fixture.handlers;

/** A complex type: an unannotated parameter of it is a model attribute, bound from request parameters. */
public class Filter {
    private String term;
    private int limit;

    public String getTerm() {
        return term;
    }

    public void setTerm(String term) {
        this.term = term;
    }

    public int getLimit() {
        return limit;
    }

    public void setLimit(int limit) {
        this.limit = limit;
    }
}
