package com.example.reportservice.model;

import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.openremote.ManagerClient;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.util.List;

/**
 * Reads the asset model from the manager's model API ({@code /api/{realm}/model}). The model is the
 * same in every realm and needs no role, so it is read as the service user ({@link ManagerClient}),
 * in its own realm, which the service can always call.
 */
public final class ModelClient {

  private final ManagerApi manager;

  public ModelClient(ManagerApi manager) {
    this.manager = manager;
  }

  /** All asset types of the manager, agents included, with their attributes. */
  public List<AssetTypeInfo> assetInfos() throws IOException, InterruptedException {
    return ManagerClient.convert(
        manager.request("GET", "/model/assetInfos", null), new TypeReference<>() {});
  }
}
