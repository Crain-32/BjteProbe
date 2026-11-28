package fixture.notify;

/** Not a component: PagerConfig registers it, as a Pager. */
public class VendorPager implements Pager {
    @Override
    public String page(String message) {
        return "vendor:" + message;
    }
}
