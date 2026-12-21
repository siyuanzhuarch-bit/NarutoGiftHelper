package com.siyuan.giftclaim;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick-settings tile 「一键领礼包」 in the pull-down panel. */
public class GiftTile extends TileService {
    @Override
    public void onStartListening() {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(Tile.STATE_INACTIVE);
        t.updateTile();
    }

    @Override
    public void onClick() {
        Launch.quick(this, "快捷开关");
    }
}
