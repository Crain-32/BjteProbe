package fixture.handlers;

import org.springframework.web.bind.annotation.RestController;

/** Implements CatalogApi with no mapping or binding annotation of its own: both are the interface's. */
@RestController
public class CatalogController implements CatalogApi {
    @Override
    public Item item(String id) {
        Item item = new Item();
        item.setId(id);
        return item;
    }

    @Override
    public Item add(Item item) {
        return item;
    }
}
