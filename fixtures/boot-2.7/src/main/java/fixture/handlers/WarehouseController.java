package fixture.handlers;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Inherits list() as it is, implements one(..) and save(..) and overrides replace(..), without annotations of its own. */
@RestController
@RequestMapping("/warehouse")
public class WarehouseController extends AbstractListController<Item> {
    @Override
    public Item one(String id) {
        Item item = new Item();
        item.setId(id);
        return item;
    }

    @Override
    public Item save(Item body) {
        return body;
    }

    @Override
    protected String remove(String id) {
        return id;
    }

    @Override
    public Item replace(String id, Item body) {
        body.setId(id);
        return body;
    }
}
