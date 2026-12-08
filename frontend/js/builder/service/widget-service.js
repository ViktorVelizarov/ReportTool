/*
 * Ported to plain JavaScript from OpenRemote's or-dashboard-builder (src/service/widget-service.ts).
 * Original: Copyright 2026, OpenRemote Inc., AGPL-3.0-or-later (https://github.com/openremote/openremote).
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

import { generateUniqueUUID, mergeObjects, objectsEqual } from "../../data/util.js";
import { widgetTypes } from "./widget-registry.js";

/** Whether two places on the grid ({ x, y, w, h } in cells) share a cell. */
const overlap = (a, b) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;

export class WidgetService {
  static getManifest(widgetTypeId) {
    const manifest = widgetTypes.get(widgetTypeId);
    if (!manifest) {
      throw new Error(`Widget manifest could not be found during widget creation. [ID=${widgetTypeId}]`);
    }
    return manifest;
  }

  /** A new widget of a type at a position of the grid, with the default config of the type. */
  static async placeNew(widgetTypeId, x, y) {
    const randomId = generateUniqueUUID();
    const manifest = this.getManifest(widgetTypeId);
    return {
      id: randomId,
      displayName: manifest.displayName,
      gridItem: {
        id: randomId,
        x,
        y,
        w: manifest.defaultColumnWidth ?? 2,
        h: manifest.defaultColumnHeight ?? 2,
        minW: manifest.minColumnWidth,
        minH: manifest.minColumnHeight,
        minPixelW: manifest.minPixelWidth,
        minPixelH: manifest.minPixelHeight,
        noResize: false,
        noMove: false,
        locked: false,
      },
      widgetConfig: manifest.getDefaultConfig(),
      widgetTypeId,
    };
  }

  /**
   * The widget at the first free place on the grid of a template, for a widget that is added without dragging: the
   * first place, row by row from the top left, where it covers no other widget, as GridStack finds a place for a widget
   * that has none (findEmptyPosition). A widget that is wider than the grid gets the width of the grid.
   */
  static atFirstFreePlace(widget, { widgets, columns: given }) {
    const columns = given || 12; // the number of GridStack when it is given none
    const w = Math.min(widget.gridItem.w, columns);
    const { h } = widget.gridItem;
    for (let cell = 0; ; cell++) {
      const place = { x: cell % columns, y: Math.floor(cell / columns), w, h };
      if (place.x + w <= columns && !widgets.some(({ gridItem }) => overlap(gridItem, place))) {
        return { ...widget, gridItem: { ...widget.gridItem, ...place } };
      }
    }
  }

  /**
   * Corrects the config of a widget to the specification of its type: fields that were added since the widget was saved
   * get their default. Gives back the same object when nothing changes, so that nothing is redrawn needlessly.
   */
  static correctToConfigSpec(manifest, widgetConfig) {
    const newConfig = mergeObjects(manifest.getDefaultConfig(), widgetConfig, false);
    return objectsEqual(newConfig, widgetConfig) ? widgetConfig : newConfig;
  }
}
