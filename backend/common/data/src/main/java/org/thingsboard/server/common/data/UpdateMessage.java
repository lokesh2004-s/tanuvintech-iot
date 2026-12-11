// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
// Modified by Tanuvintech 2026 (M8): upstream product name removed from user-visible text.
package org.thingsboard.server.common.data;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serializable;

@Schema
@Data
public class UpdateMessage implements Serializable {

    @Schema(description = "'True' if new platform update is available.")
    private final boolean updateAvailable;
    @Schema(description = "Current platform version.")
    private final String currentVersion;
    @Schema(description = "Latest platform version.")
    private final String latestVersion;
    @Schema(description = "Upgrade instructions URL.")
    private final String upgradeInstructionsUrl;
    @Schema(description = "Current platform version release notes URL.")
    private final String currentVersionReleaseNotesUrl;
    @Schema(description = "Latest platform version release notes URL.")
    private final String latestVersionReleaseNotesUrl;

}
