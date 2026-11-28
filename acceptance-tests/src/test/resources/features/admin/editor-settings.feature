@acceptance @spec:admin @real-time
Feature: Editor settings persist in the userDir

  Background:
    Given a Knotengruen runtime with the common, function and host node modules

  Scenario: User settings and the update-notification answer survive an admin restart
    Given a KnotengruenAdmin with a FileAdminSettingsStore in an empty userDir
    When the editor posts user settings {"telemetryEnabled": false, "editor": {"view": {"grid": true}}} to "/settings/user"
    And the admin is stopped and started again with a new FileAdminSettingsStore on the same userDir
    Then "GET /settings" reports "telemetryEnabled": false
    And "GET /settings/user" returns {"editor": {"view": {"grid": true}}}
    And the file "<userDir>/.config.users.json" is {"_": {"editor": {"view": {"grid": true}}}} indented with 4 spaces
    And the file "<userDir>/.config.runtime.json" is {"telemetryEnabled": false} indented with 4 spaces
