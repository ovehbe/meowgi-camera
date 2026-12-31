# Key Mapper profiles

A profile is an optional backup for [Key Mapper](https://github.com/keymapperorg/KeyMapper). The camera works without it. Choose the profile for your keypad. Scan codes can differ across phones and ROMs.

| Phone | Download | Mappings |
| --- | --- | --- |
| Duoqin F22 Pro | [Importable ZIP](https://github.com/ovehbe/meowgi-camera/raw/refs/heads/main/keymapper/f22-pro/Meowgi-Camera-F22-Pro-Key-Mapper.zip) · [Repository copy](f22-pro/Meowgi-Camera-F22-Pro-Key-Mapper.zip) | 21 in one **Meowgi Camera** group |

## Import on the phone

1. Open Meowgi Camera once and allow camera access. Install [Key Mapper](https://github.com/keymapperorg/KeyMapper) and enable its accessibility service.
2. Back up any existing mappings. Download the ZIP on your phone and leave it zipped.
3. In Key Mapper, open the menu, choose **Import** and select the ZIP. Choose **Append** if asked. On older versions the command may be called **Restore**. If the backup is too new, update Key Mapper.
4. Check the **Meowgi Camera** group has **App is open → Meowgi Camera**. Disable any older mappings for the same buttons that also run in the camera. Import once to avoid duplicates.
5. Open Meowgi and press D-pad up, then down. Zoom should change only in the camera. Center follows the on-screen shutter and a long press starts the two-second timer. Leave Back and Power unmapped.

See the [full keypad layout and manual setup](../README.md#key-mapper). If a key differs on your ROM, record its trigger again in Key Mapper and keep its existing action. To undo the import, disable or remove only the imported group.

## Contribute another phone

1. Create one group limited to **App is open → Meowgi Camera**. Use **Meowgi · Center button** (`dev.meowgi.camera/.CenterButton`) for a single center press. Leave Back and Power alone.
2. Export only that group. Check the ZIP and its `data.json` for unrelated mappings, personal information, device identifiers, credentials and other files before sharing it publicly.
3. Add the ZIP in `keymapper/<device-model>/` and add a row above. Include your phone, Android/ROM and Key Mapper versions, any differences from the suggested layout, and what you tested in your pull request.
4. Test import and long presses on the target phone. Check that one press fires once and that the keypad works normally in another app.
