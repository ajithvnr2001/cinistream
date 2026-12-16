package androidx.compose.material.icons.rounded

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

private fun roundedIcon(name: String, pathData: String): ImageVector =
    ImageVector.Builder(
        name = "Rounded.$name",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            pathFillType = PathFillType.NonZero,
            fill = SolidColor(Color.Black)
        )
    }.build()

private val _aspectRatio by lazy {
    roundedIcon(
        "AspectRatio",
        "M19,12h-2v3h-3v2h4c0.55,0 1,-0.45 1,-1V12zM7,9h3V7H6C5.45,7 5,7.45 5,8v4h2V9zM21,3H3C1.9,3 1,3.9 1,5v14c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V5C23,3.9 22.1,3 21,3zM20,19.01H4c-0.55,0 -1,-0.45 -1,-1V5.99c0,-0.55 0.45,-1 1,-1h16c0.55,0 1,0.45 1,1v12.02C21,18.56 20.55,19.01 20,19.01z"
    )
}

private val _autoAwesome by lazy {
    roundedIcon(
        "AutoAwesome",
        "M19,9l1.25,-2.75L23,5l-2.75,-1.25L19,1l-1.25,2.75L15,5l2.75,1.25L19,9zM11.5,9.5L9,4L6.5,9.5L1,12l5.5,2.5L9,20l2.5,-5.5L17,12L11.5,9.5zM19,15l-1.25,2.75L15,19l2.75,1.25L19,23l1.25,-2.75L23,19l-2.75,-1.25L19,15z"
    )
}

private val _closedCaptionDisabled by lazy {
    roundedIcon(
        "ClosedCaptionDisabled",
        "M6.83,4H19c1.1,0 2,0.9 2,2v12c0,0.05 -0.01,0.1 -0.02,0.16l-3.38,-3.38C17.84,14.59 18,14.32 18,14v-1h-1.5v0.5h-0.17l-1.83,-1.83V10.5h2V11H18v-1c0,-0.55 -0.45,-1 -1,-1h-3c-0.55,0 -1,0.45 -1,1v0.17L6.83,4zM20.49,21.9c-0.39,0.39 -1.02,0.39 -1.41,0L17.17,20H5c-1.11,0 -2,-0.9 -2,-2V6c0,-0.05 0.02,-0.1 0.02,-0.15L2.1,4.93c-0.39,-0.39 -0.39,-1.02 0,-1.41s1.02,-0.39 1.41,0l16.97,16.97C20.88,20.88 20.88,21.51 20.49,21.9zM11,13.83L10.17,13H9.5v0.5h-2v-3h0.17L6.4,9.22C6.16,9.41 6,9.68 6,10v4c0,0.55 0.45,1 1,1h3c0.55,0 1,-0.45 1,-1V13.83z"
    )
}

private val _contentPaste by lazy {
    roundedIcon(
        "ContentPaste",
        "M19,2h-4.18C14.4,0.84 13.3,0 12,0S9.6,0.84 9.18,2H5C3.9,2 3,2.9 3,4v16c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V4C21,2.9 20.1,2 19,2zM12,2c0.55,0 1,0.45 1,1s-0.45,1 -1,1s-1,-0.45 -1,-1S11.45,2 12,2zM18,20H6c-0.55,0 -1,-0.45 -1,-1V5c0,-0.55 0.45,-1 1,-1h1v2c0,0.55 0.45,1 1,1h8c0.55,0 1,-0.45 1,-1V4h1c0.55,0 1,0.45 1,1v14C19,19.55 18.55,20 18,20z"
    )
}

private val _deleteOutline by lazy {
    roundedIcon(
        "DeleteOutline",
        "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V9c0,-1.1 -0.9,-2 -2,-2H8C6.9,7 6,7.9 6,9V19zM9,9h6c0.55,0 1,0.45 1,1v8c0,0.55 -0.45,1 -1,1H9c-0.55,0 -1,-0.45 -1,-1v-8C8,9.45 8.45,9 9,9zM15.5,4l-0.71,-0.71C14.61,3.11 14.35,3 14.09,3H9.91c-0.26,0 -0.52,0.11 -0.7,0.29L8.5,4H6C5.45,4 5,4.45 5,5s0.45,1 1,1h12c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H15.5z"
    )
}

private val _dns by lazy {
    roundedIcon(
        "Dns",
        "M19,13H5c-1.1,0 -2,0.9 -2,2v4c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2v-4C21,13.9 20.1,13 19,13zM7,19c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2s2,0.9 2,2S8.1,19 7,19zM19,3H5C3.9,3 3,3.9 3,5v4c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5C21,3.9 20.1,3 19,3zM7,9C5.9,9 5,8.1 5,7s0.9,-2 2,-2s2,0.9 2,2S8.1,9 7,9z"
    )
}

private val _errorOutline by lazy {
    roundedIcon(
        "ErrorOutline",
        "M12,7c0.55,0 1,0.45 1,1v4c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V8C11,7.45 11.45,7 12,7zM11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8s8,3.58 8,8S16.42,20 12,20zM13,17h-2v-2h2V17z"
    )
}

private val _fastForward by lazy {
    roundedIcon(
        "FastForward",
        "M5.58,16.89l5.77,-4.07c0.56,-0.4 0.56,-1.24 0,-1.63L5.58,7.11C4.91,6.65 4,7.12 4,7.93v8.14C4,16.88 4.91,17.35 5.58,16.89zM13,7.93v8.14c0,0.81 0.91,1.28 1.58,0.82l5.77,-4.07c0.56,-0.4 0.56,-1.24 0,-1.63l-5.77,-4.07C13.91,6.65 13,7.12 13,7.93z"
    )
}

private val _fastRewind by lazy {
    roundedIcon(
        "FastRewind",
        "M11,16.07V7.93c0,-0.81 -0.91,-1.28 -1.58,-0.82l-5.77,4.07c-0.56,0.4 -0.56,1.24 0,1.63l5.77,4.07C10.09,17.35 11,16.88 11,16.07zM12.66,12.82l5.77,4.07c0.66,0.47 1.58,-0.01 1.58,-0.82V7.93c0,-0.81 -0.91,-1.28 -1.58,-0.82l-5.77,4.07C12.09,11.58 12.09,12.42 12.66,12.82z"
    )
}

private val _folderOpen by lazy {
    roundedIcon(
        "FolderOpen",
        "M20,6h-8l-1.41,-1.41C10.21,4.21 9.7,4 9.17,4H4C2.9,4 2.01,4.9 2.01,6L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8C22,6.9 21.1,6 20,6zM19,18H5c-0.55,0 -1,-0.45 -1,-1V9c0,-0.55 0.45,-1 1,-1h14c0.55,0 1,0.45 1,1v8C20,17.55 19.55,18 19,18z"
    )
}

private val _forward10 by lazy {
    roundedIcon(
        "Forward10",
        "M18,13c0,3.31 -2.69,6 -6,6s-6,-2.69 -6,-6s2.69,-6 6,-6v2.79c0,0.45 0.54,0.67 0.85,0.35l3.79,-3.79c0.2,-0.2 0.2,-0.51 0,-0.71l-3.79,-3.79C12.54,1.54 12,1.76 12,2.21V5c-4.42,0 -8,3.58 -8,8c0,4.42 3.58,8 8,8s8,-3.58 8,-8H18zM10.89,16h-0.85v-3.26l-1.01,0.31v-0.69l1.77,-0.63h0.09V16zM15.17,14.24c0,0.32 -0.03,0.6 -0.1,0.82c-0.06,0.23 -0.16,0.42 -0.29,0.57c-0.13,0.15 -0.28,0.26 -0.47,0.33c-0.18,0.07 -0.39,0.1 -0.62,0.1c-0.23,0 -0.44,-0.03 -0.62,-0.1c-0.18,-0.07 -0.34,-0.18 -0.47,-0.33c-0.13,-0.15 -0.23,-0.34 -0.29,-0.57c-0.07,-0.23 -0.1,-0.5 -0.1,-0.82v-0.74c0,-0.32 0.03,-0.6 0.1,-0.82c0.07,-0.23 0.16,-0.42 0.29,-0.57c0.13,-0.15 0.28,-0.26 0.47,-0.33c0.18,-0.07 0.39,-0.1 0.62,-0.1c0.23,0 0.44,0.03 0.62,0.1c0.18,0.07 0.34,0.18 0.47,0.33c0.13,0.15 0.22,0.34 0.29,0.57c0.07,0.23 0.1,0.5 0.1,0.82V14.24zM14.32,13.38c0,-0.19 -0.01,-0.35 -0.04,-0.48c-0.02,-0.13 -0.06,-0.23 -0.12,-0.31c-0.05,-0.08 -0.12,-0.14 -0.2,-0.17c-0.08,-0.03 -0.17,-0.05 -0.27,-0.05c-0.1,0 -0.19,0.02 -0.27,0.05c-0.08,0.03 -0.14,0.09 -0.2,0.17c-0.05,0.08 -0.09,0.18 -0.12,0.31c-0.02,0.13 -0.04,0.29 -0.04,0.48v0.97c0,0.19 0.01,0.35 0.04,0.48c0.03,0.13 0.07,0.24 0.12,0.32c0.05,0.08 0.12,0.14 0.2,0.17c0.08,0.04 0.17,0.05 0.27,0.05c0.1,0 0.19,-0.02 0.27,-0.05c0.08,-0.03 0.15,-0.09 0.2,-0.17c0.05,-0.08 0.09,-0.19 0.12,-0.32c0.03,-0.13 0.04,-0.29 0.04,-0.48V13.38z"
    )
}

private val _graphicEq by lazy {
    roundedIcon(
        "GraphicEq",
        "M8,18c0.55,0 1,-0.45 1,-1V7c0,-0.55 -0.45,-1 -1,-1S7,6.45 7,7v10C7,17.55 7.45,18 8,18zM12,22c0.55,0 1,-0.45 1,-1V3c0,-0.55 -0.45,-1 -1,-1s-1,0.45 -1,1v18C11,21.55 11.45,22 12,22zM4,14c0.55,0 1,-0.45 1,-1v-2c0,-0.55 -0.45,-1 -1,-1s-1,0.45 -1,1v2C3,13.55 3.45,14 4,14zM16,18c0.55,0 1,-0.45 1,-1V7c0,-0.55 -0.45,-1 -1,-1s-1,0.45 -1,1v10C15,17.55 15.45,18 16,18zM19,11v2c0,0.55 0.45,1 1,1s1,-0.45 1,-1v-2c0,-0.55 -0.45,-1 -1,-1S19,10.45 19,11z"
    )
}

private val _highQuality by lazy {
    roundedIcon(
        "HighQuality",
        "M19,4H5C3.89,4 3,4.9 3,6v12c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V6C21,4.9 20.1,4 19,4zM11,14.25c0,0.41 -0.34,0.75 -0.75,0.75S9.5,14.66 9.5,14.25V13h-2v1.25C7.5,14.66 7.16,15 6.75,15S6,14.66 6,14.25v-4.5C6,9.34 6.34,9 6.75,9S7.5,9.34 7.5,9.75v1.75h2V9.75C9.5,9.34 9.84,9 10.25,9S11,9.34 11,9.75V14.25zM18,14c0,0.55 -0.45,1 -1,1h-0.75v0.75c0,0.41 -0.34,0.75 -0.75,0.75s-0.75,-0.34 -0.75,-0.75V15H14c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h3c0.55,0 1,0.45 1,1V14zM14.5,13.5h2v-3h-2V13.5z"
    )
}

private val _key by lazy {
    roundedIcon(
        "Key",
        "M20.59,10h-7.94C11.83,7.67 9.61,6 7,6c-3.31,0 -6,2.69 -6,6s2.69,6 6,6c2.61,0 4.83,-1.67 5.65,-4H13l1.29,1.29c0.39,0.39 1.02,0.39 1.41,0L17,14l1.29,1.29c0.39,0.39 1.03,0.39 1.42,0l2.59,-2.61c0.39,-0.39 0.39,-1.03 0,-1.42l-0.99,-0.97C21.11,10.1 20.86,10 20.59,10zM7,15c-1.65,0 -3,-1.35 -3,-3s1.35,-3 3,-3s3,1.35 3,3S8.65,15 7,15z"
    )
}

private val _link by lazy {
    roundedIcon(
        "Link",
        "M17,7h-3c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h3c1.65,0 3,1.35 3,3s-1.35,3 -3,3h-3c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h3c2.76,0 5,-2.24 5,-5S19.76,7 17,7zM8,12c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H9C8.45,11 8,11.45 8,12zM10,15H7c-1.65,0 -3,-1.35 -3,-3s1.35,-3 3,-3h3c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h3c0.55,0 1,-0.45 1,-1S10.55,15 10,15z"
    )
}

private val _lockOpen by lazy {
    roundedIcon(
        "LockOpen",
        "M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6h2c0,-1.66 1.34,-3 3,-3s3,1.34 3,3v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10C20,8.9 19.1,8 18,8zM18,19c0,0.55 -0.45,1 -1,1H7c-0.55,0 -1,-0.45 -1,-1v-8c0,-0.55 0.45,-1 1,-1h10c0.55,0 1,0.45 1,1V19zM12,17c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2s-2,0.9 -2,2S10.9,17 12,17z"
    )
}

private val _memory by lazy {
    roundedIcon(
        "Memory",
        "M15,9H9v6h6V9zM13,13h-2v-2h2V13zM21,11V9h-2V7c0,-1.1 -0.9,-2 -2,-2h-2V3h-2v2h-2V3H9v2H7C5.9,5 5,5.9 5,7v2H3v2h2v2H3v2h2v2c0,1.1 0.9,2 2,2h2v2h2v-2h2v2h2v-2h2c1.1,0 2,-0.9 2,-2v-2h2v-2h-2v-2H21zM17,17H7V7h10V17z"
    )
}

private val _movie by lazy {
    roundedIcon(
        "Movie",
        "M18,4l2,4h-3l-2,-4h-2l2,4h-3l-2,-4H8l2,4H7L5,4H4C2.9,4 2.01,4.9 2.01,6L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V4H18z"
    )
}

private val _networkCheck by lazy {
    roundedIcon(
        "NetworkCheck",
        "M15.9,5c-0.17,0 -0.32,0.09 -0.41,0.23l-0.07,0.15l-5.18,11.65c-0.16,0.29 -0.26,0.61 -0.26,0.96c0,1.11 0.9,2.01 2.01,2.01c0.96,0 1.77,-0.68 1.96,-1.59l0.01,-0.03L16.4,5.5c0,-0.28 -0.22,-0.5 -0.5,-0.5zM1,9l2,2c2.88,-2.88 6.79,-4.08 10.53,-3.62l1.19,-2.68C9.89,3.84 4.74,5.27 1,9zM21,11l2,-2c-1.64,-1.64 -3.55,-2.82 -5.59,-3.57l-0.53,2.82C18.38,8.88 19.78,9.79 21,11zM17,15l2,-2c-0.8,-0.8 -1.7,-1.42 -2.66,-1.89l-0.55,2.92C16.21,14.32 16.62,14.63 17,15zM5,13l2,2c1.13,-1.13 2.56,-1.79 4.03,-2l1.28,-2.88C9.68,9.89 6.99,11.01 5,13z"
    )
}

private val _pause by lazy {
    roundedIcon(
        "Pause",
        "M8,19c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2S6,5.9 6,7v10C6,18.1 6.9,19 8,19zM14,7v10c0,1.1 0.9,2 2,2s2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2S14,5.9 14,7z"
    )
}

private val _playlistPlay by lazy {
    roundedIcon(
        "PlaylistPlay",
        "M4,10h10c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H4C3.45,8 3,8.45 3,9S3.45,10 4,10zM4,6h10c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H4C3.45,4 3,4.45 3,5S3.45,6 4,6zM4,14h6c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1S3.45,14 4,14zM14,13.88v4.24c0,0.4 0.44,0.64 0.78,0.42l3.39,-2.12c0.32,-0.2 0.32,-0.65 0,-0.85l-3.39,-2.12C14.44,13.24 14,13.48 14,13.88z"
    )
}

private val _powerSettingsNew by lazy {
    roundedIcon(
        "PowerSettingsNew",
        "M12,3c-0.55,0 -1,0.45 -1,1v8c0,0.55 0.45,1 1,1s1,-0.45 1,-1V4C13,3.45 12.55,3 12,3zM17.14,5.86c-0.39,0.39 -0.38,1 -0.01,1.39c1.13,1.2 1.83,2.8 1.87,4.57c0.09,3.83 -3.08,7.13 -6.91,7.17C8.18,19.05 5,15.9 5,12c0,-1.84 0.71,-3.51 1.87,-4.76c0.37,-0.39 0.37,-1 -0.01,-1.38c-0.4,-0.4 -1.05,-0.39 -1.43,0.02C3.98,7.42 3.07,9.47 3,11.74c-0.14,4.88 3.83,9.1 8.71,9.25c5.1,0.16 9.29,-3.93 9.29,-9c0,-2.37 -0.92,-4.51 -2.42,-6.11C18.19,5.48 17.53,5.47 17.14,5.86z"
    )
}

private val _public by lazy {
    roundedIcon(
        "Public",
        "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10s10,-4.48 10,-10S17.52,2 12,2zM11,19.93c-3.95,-0.49 -7,-3.85 -7,-7.93c0,-0.62 0.08,-1.21 0.21,-1.79L9,15v1c0,1.1 0.9,2 2,2V19.93zM17.9,17.39c-0.26,-0.81 -1,-1.39 -1.9,-1.39h-1v-3c0,-0.55 -0.45,-1 -1,-1H8v-2h2c0.55,0 1,-0.45 1,-1V7h2c1.1,0 2,-0.9 2,-2V4.59c2.93,1.19 5,4.06 5,7.41C20,14.08 19.2,15.97 17.9,17.39z"
    )
}

private val _pushPin by lazy {
    roundedIcon(
        "PushPin",
        "M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1l1,-1v-7H19v-2C17.34,12 16,10.66 16,9z"
    )
}

private val _radioButtonUnchecked by lazy {
    roundedIcon(
        "RadioButtonUnchecked",
        "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10s10,-4.48 10,-10S17.52,2 12,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8s8,3.58 8,8S16.42,20 12,20z"
    )
}

private val _remove by lazy {
    roundedIcon(
        "Remove",
        "M18,13H6c-0.55,0 -1,-0.45 -1,-1s0.45,-1 1,-1h12c0.55,0 1,0.45 1,1S18.55,13 18,13z"
    )
}

private val _replay10 by lazy {
    roundedIcon(
        "Replay10",
        "M11.99,5V2.21c0,-0.45 -0.54,-0.67 -0.85,-0.35l-3.79,3.79c-0.2,0.2 -0.2,0.51 0,0.71l3.79,3.79c0.31,0.31 0.85,0.09 0.85,-0.35V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6s-6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8C20,8.58 16.41,5 11.99,5zM10.89,16h-0.85v-3.26l-1.01,0.31v-0.69l1.77,-0.63h0.09V16zM15.17,14.24c0,0.32 -0.03,0.6 -0.1,0.82c-0.06,0.23 -0.16,0.42 -0.29,0.57c-0.13,0.15 -0.28,0.26 -0.47,0.33c-0.18,0.07 -0.39,0.1 -0.62,0.1c-0.23,0 -0.44,-0.03 -0.62,-0.1c-0.18,-0.07 -0.34,-0.18 -0.47,-0.33c-0.13,-0.15 -0.23,-0.34 -0.29,-0.57c-0.07,-0.23 -0.1,-0.5 -0.1,-0.82v-0.74c0,-0.32 0.03,-0.6 0.1,-0.82c0.07,-0.23 0.16,-0.42 0.29,-0.57c0.13,-0.15 0.28,-0.26 0.47,-0.33c0.18,-0.07 0.39,-0.1 0.62,-0.1c0.23,0 0.44,0.03 0.62,0.1c0.18,0.07 0.34,0.18 0.47,0.33c0.13,0.15 0.22,0.34 0.29,0.57c0.07,0.23 0.1,0.5 0.1,0.82V14.24zM14.32,13.38c0,-0.19 -0.01,-0.35 -0.04,-0.48c-0.02,-0.13 -0.06,-0.23 -0.12,-0.31c-0.05,-0.08 -0.12,-0.14 -0.2,-0.17c-0.08,-0.03 -0.17,-0.05 -0.27,-0.05c-0.1,0 -0.19,0.02 -0.27,0.05c-0.08,0.03 -0.14,0.09 -0.2,0.17c-0.05,0.08 -0.09,0.18 -0.12,0.31c-0.02,0.13 -0.04,0.29 -0.04,0.48v0.97c0,0.19 0.01,0.35 0.04,0.48c0.03,0.13 0.07,0.24 0.12,0.32c0.05,0.08 0.12,0.14 0.2,0.17c0.08,0.04 0.17,0.05 0.27,0.05c0.1,0 0.19,-0.02 0.27,-0.05c0.08,-0.03 0.15,-0.09 0.2,-0.17c0.05,-0.08 0.09,-0.19 0.12,-0.32c0.03,-0.13 0.04,-0.29 0.04,-0.48V13.38z"
    )
}

private val _screenRotation by lazy {
    roundedIcon(
        "ScreenRotation",
        "M16.48,2.52c3.27,1.55 5.61,4.72 5.97,8.48h1.5C23.44,4.84 18.29,0 12,0l-0.66,0.03l3.81,3.81L16.48,2.52zM10.23,1.75c-0.59,-0.59 -1.54,-0.59 -2.12,0L1.75,8.11c-0.59,0.59 -0.59,1.54 0,2.12l12.02,12.02c0.59,0.59 1.54,0.59 2.12,0l6.36,-6.36c0.59,-0.59 0.59,-1.54 0,-2.12L10.23,1.75zM14.83,21.19L2.81,9.17l6.36,-6.36l12.02,12.02L14.83,21.19zM7.52,21.48C4.25,19.94 1.91,16.76 1.55,13H0.05C0.56,19.16 5.71,24 12,24l0.66,-0.03l-3.81,-3.81L7.52,21.48z"
    )
}

private val _shield by lazy {
    roundedIcon(
        "Shield",
        "M11.3,2.26l-6,2.25C4.52,4.81 4,5.55 4,6.39v4.7c0,5.05 3.41,9.76 8,10.91c4.59,-1.15 8,-5.86 8,-10.91v-4.7c0,-0.83 -0.52,-1.58 -1.3,-1.87l-6,-2.25C12.25,2.09 11.75,2.09 11.3,2.26z"
    )
}

private val _skipNext by lazy {
    roundedIcon(
        "SkipNext",
        "M7.58,16.89l5.77,-4.07c0.56,-0.4 0.56,-1.24 0,-1.63L7.58,7.11C6.91,6.65 6,7.12 6,7.93v8.14C6,16.88 6.91,17.35 7.58,16.89zM16,7v10c0,0.55 0.45,1 1,1s1,-0.45 1,-1V7c0,-0.55 -0.45,-1 -1,-1S16,6.45 16,7z"
    )
}

private val _speed by lazy {
    roundedIcon(
        "Speed",
        "M20.38,8.57l-1.23,1.85c0.54,1.12 0.85,2.37 0.85,3.7c0,1.25 -0.27,2.44 -0.76,3.51c-0.14,0.31 -0.46,0.51 -0.8,0.51H5.56c-0.34,0 -0.66,-0.2 -0.8,-0.51C4.27,16.56 4,15.37 4,14.12c0,-4.42 3.58,-8 8,-8c1.61,0 3.11,0.48 4.37,1.3l1.85,-1.23C16.43,4.82 14.31,4 12,4C6.48,4 2,8.48 2,14c0,2.25 0.75,4.33 2.01,6h15.98C21.25,18.33 22,16.25 22,14C22,12.01 21.41,10.15 20.38,8.57zM10.59,15.41c0.78,0.78 2.05,0.78 2.83,0l5.66,-8.49l-8.49,5.66C9.81,13.36 9.81,14.63 10.59,15.41z"
    )
}

private val _subtitles by lazy {
    roundedIcon(
        "Subtitles",
        "M20,4H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6C22,4.9 21.1,4 20,4zM5,12h2c0.55,0 1,0.45 1,1s-0.45,1 -1,1H5c-0.55,0 -1,-0.45 -1,-1S4.45,12 5,12zM13,18H5c-0.55,0 -1,-0.45 -1,-1s0.45,-1 1,-1h8c0.55,0 1,0.45 1,1S13.55,18 13,18zM19,18h-2c-0.55,0 -1,-0.45 -1,-1s0.45,-1 1,-1h2c0.55,0 1,0.45 1,1S19.55,18 19,18zM19,14h-8c-0.55,0 -1,-0.45 -1,-1s0.45,-1 1,-1h8c0.55,0 1,0.45 1,1S19.55,14 19,14z"
    )
}

private val _swapHoriz by lazy {
    roundedIcon(
        "SwapHoriz",
        "M6.14,11.86l-2.78,2.79c-0.19,0.2 -0.19,0.51 0,0.71l2.78,2.79c0.31,0.32 0.85,0.09 0.85,-0.35V16H13c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H6.99v-1.79C6.99,11.76 6.45,11.54 6.14,11.86zM20.65,8.65l-2.78,-2.79C17.56,5.54 17.02,5.76 17.02,6.21V8H11c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h6.02v1.79c0,0.45 0.54,0.67 0.85,0.35l2.78,-2.79C20.84,9.16 20.84,8.84 20.65,8.65z"
    )
}

private val _tune by lazy {
    roundedIcon(
        "Tune",
        "M3,18c0,0.55 0.45,1 1,1h5v-2H4C3.45,17 3,17.45 3,18zM3,6c0,0.55 0.45,1 1,1h9V5H4C3.45,5 3,5.45 3,6zM13,20v-1h7c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1h-7v-1c0,-0.55 -0.45,-1 -1,-1s-1,0.45 -1,1v4c0,0.55 0.45,1 1,1S13,20.55 13,20zM7,10v1H4c-0.55,0 -1,0.45 -1,1s0.45,1 1,1h3v1c0,0.55 0.45,1 1,1s1,-0.45 1,-1v-4c0,-0.55 -0.45,-1 -1,-1S7,9.45 7,10zM21,12c0,-0.55 -0.45,-1 -1,-1h-9v2h9C20.55,13 21,12.55 21,12zM16,9c0.55,0 1,-0.45 1,-1V7h3c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1h-3V4c0,-0.55 -0.45,-1 -1,-1s-1,0.45 -1,1v4C15,8.55 15.45,9 16,9z"
    )
}

private val _tv by lazy {
    roundedIcon(
        "Tv",
        "M21,3H3C1.9,3 1,3.9 1,5v12c0,1.1 0.9,2 2,2h5v1c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1v-1h5c1.1,0 1.99,-0.9 1.99,-2L23,5C23,3.9 22.1,3 21,3zM20,17H4c-0.55,0 -1,-0.45 -1,-1V6c0,-0.55 0.45,-1 1,-1h16c0.55,0 1,0.45 1,1v10C21,16.55 20.55,17 20,17z"
    )
}

private val _videoFile by lazy {
    roundedIcon(
        "VideoFile",
        "M13.17,2H6C4.9,2 4,2.9 4,4v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8.83c0,-0.53 -0.21,-1.04 -0.59,-1.41l-4.83,-4.83C14.21,2.21 13.7,2 13.17,2zM13,9V3.5L18.5,9H13zM14,14l2,-1.06v4.12L14,16v1c0,0.55 -0.45,1 -1,1H9c-0.55,0 -1,-0.45 -1,-1v-4c0,-0.55 0.45,-1 1,-1h4c0.55,0 1,0.45 1,1V14z"
    )
}

private val _videoLibrary by lazy {
    roundedIcon(
        "VideoLibrary",
        "M3,6C2.45,6 2,6.45 2,7v13c0,1.1 0.9,2 2,2h13c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H5c-0.55,0 -1,-0.45 -1,-1V7C4,6.45 3.55,6 3,6zM20,2H8C6.9,2 6,2.9 6,4v12c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4C22,2.9 21.1,2 20,2zM12,13.48V6.52c0,-0.41 0.47,-0.65 0.8,-0.4l4.67,3.48c0.27,0.2 0.27,0.6 0,0.8l-4.67,3.48C12.47,14.13 12,13.89 12,13.48z"
    )
}

private val _visibility by lazy {
    roundedIcon(
        "Visibility",
        "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5C21.27,7.61 17,4.5 12,4.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5s5,2.24 5,5S14.76,17 12,17zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3s3,-1.34 3,-3S13.66,9 12,9z"
    )
}

private val _visibilityOff by lazy {
    roundedIcon(
        "VisibilityOff",
        "M12,6.5c2.76,0 5,2.24 5,5c0,0.51 -0.1,1 -0.24,1.46l3.06,3.06c1.39,-1.23 2.49,-2.77 3.18,-4.53C21.27,7.11 17,4 12,4c-1.27,0 -2.49,0.2 -3.64,0.57l2.17,2.17C11,6.6 11.49,6.5 12,6.5zM2.71,3.16c-0.39,0.39 -0.39,1.02 0,1.41l1.97,1.97C3.06,7.83 1.77,9.53 1,11.5C2.73,15.89 7,19 12,19c1.52,0 2.97,-0.3 4.31,-0.82l2.72,2.72c0.39,0.39 1.02,0.39 1.41,0s0.39,-1.02 0,-1.41L4.13,3.16C3.74,2.77 3.1,2.77 2.71,3.16zM12,16.5c-2.76,0 -5,-2.24 -5,-5c0,-0.77 0.18,-1.5 0.49,-2.14l1.57,1.57C9.02,11.11 9,11.3 9,11.5c0,1.66 1.34,3 3,3c0.2,0 0.39,-0.02 0.57,-0.06l1.57,1.57C13.5,16.32 12.77,16.5 12,16.5z"
    )
}

private val _vpnKey by lazy {
    roundedIcon(
        "VpnKey",
        "M12.65,10C11.83,7.67 9.61,6 7,6c-3.31,0 -6,2.69 -6,6s2.69,6 6,6c2.61,0 4.83,-1.67 5.65,-4H17v2c0,1.1 0.9,2 2,2s2,-0.9 2,-2v-2c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2H12.65zM7,14c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2s2,0.9 2,2S8.1,14 7,14z"
    )
}

private val _brightness6 by lazy {
    roundedIcon(
        "Brightness6",
        "M20,15.31l2.6,-2.6c0.39,-0.39 0.39,-1.02 0,-1.41L20,8.69V5c0,-0.55 -0.45,-1 -1,-1h-3.69l-2.6,-2.6c-0.39,-0.39 -1.02,-0.39 -1.41,0L8.69,4H5C4.45,4 4,4.45 4,5v3.69l-2.6,2.6c-0.39,0.39 -0.39,1.02 0,1.41L4,15.3V19c0,0.55 0.45,1 1,1h3.69l2.6,2.6c0.39,0.39 1.02,0.39 1.41,0l2.6,-2.6H19c0.55,0 1,-0.45 1,-1V15.31zM12,18V6c3.31,0 6,2.69 6,6S15.31,18 12,18z"
    )
}

private val _headphones by lazy {
    roundedIcon(
        "Headphones",
        "M12,3c-4.97,0 -9,4.03 -9,9v7c0,1.1 0.9,2 2,2h2c1.1,0 2,-0.9 2,-2v-4c0,-1.1 -0.9,-2 -2,-2H5v-1c0,-3.87 3.13,-7 7,-7s7,3.13 7,7v1h-2c-1.1,0 -2,0.9 -2,2v4c0,1.1 0.9,2 2,2h2c1.1,0 2,-0.9 2,-2v-7C21,7.03 16.97,3 12,3z"
    )
}

private val _pictureInPictureAlt by lazy {
    roundedIcon(
        "PictureInPictureAlt",
        "M18,11h-6c-0.55,0 -1,0.45 -1,1v4c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1v-4C19,11.45 18.55,11 18,11zM23,19V4.98C23,3.88 22.1,3 21,3H3C1.9,3 1,3.88 1,4.98V19c0,1.1 0.9,2 2,2h18C22.1,21 23,20.1 23,19zM20,19.02H4c-0.55,0 -1,-0.45 -1,-1V5.97c0,-0.55 0.45,-1 1,-1h16c0.55,0 1,0.45 1,1v12.05C21,18.57 20.55,19.02 20,19.02z"
    )
}

private val _sync by lazy {
    roundedIcon(
        "Sync",
        "M12,4V2.21c0,-0.45 -0.54,-0.67 -0.85,-0.35l-2.79,2.79c-0.2,0.2 -0.2,0.51 0,0.71l2.79,2.79C11.46,8.46 12,8.24 12,7.79V6c3.31,0 6,2.69 6,6c0,0.79 -0.15,1.56 -0.44,2.25c-0.15,0.36 -0.04,0.77 0.23,1.04c0.51,0.51 1.37,0.33 1.64,-0.34C19.8,14.04 20,13.04 20,12C20,7.58 16.42,4 12,4zM12,18c-3.31,0 -6,-2.69 -6,-6c0,-0.79 0.15,-1.56 0.44,-2.25c0.15,-0.36 0.04,-0.77 -0.23,-1.04c-0.51,-0.51 -1.37,-0.33 -1.64,0.34C4.2,9.96 4,10.96 4,12c0,4.42 3.58,8 8,8v1.79c0,0.45 0.54,0.67 0.85,0.35l2.79,-2.79c0.2,-0.2 0.2,-0.51 0,-0.71l-2.79,-2.79C12.54,15.54 12,15.76 12,16.21V18z"
    )
}

private val _zoomIn by lazy {
    roundedIcon(
        "ZoomIn",
        "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5C16,5.91 13.09,3 9.5,3S3,5.91 3,9.5S5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19L15.5,14zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5S14,7.01 14,9.5S11.99,14 9.5,14zM11.5,9h-1.5V7.5C10,7.22 9.78,7 9.5,7S9,7.22 9,7.5V9H7.5C7.22,9 7,9.22 7,9.5S7.22,10 7.5,10H9v1.5C9,11.78 9.22,12 9.5,12s0.5,-0.22 0.5,-0.5V10h1.5c0.28,0 0.5,-0.22 0.5,-0.5S11.78,9 11.5,9z"
    )
}

private val _bedtime by lazy {
    roundedIcon(
        "Bedtime",
        "M11.65,3.46c0.27,-0.71 -0.36,-1.45 -1.12,-1.34C5.76,2.85 2,6.99 2,12c0,5.52 4.48,10 10,10c4.18,0 7.77,-2.57 9.26,-6.22c0.29,-0.72 -0.34,-1.47 -1.1,-1.33C19.55,14.57 18.92,14.63 18.28,14.63c-4.74,0 -8.59,-3.84 -8.59,-8.59C9.69,5.12 10.42,4.16 11.65,3.46z"
    )
}

private val _download by lazy {
    roundedIcon(
        "Download",
        "M16.59,9H15V4c0,-0.55 -0.45,-1 -1,-1h-4C9.45,3 9,3.45 9,4v5H7.41c-0.89,0 -1.34,1.08 -0.71,1.71l4.59,4.59c0.39,0.39 1.02,0.39 1.41,0l4.59,-4.59C17.92,10.08 17.48,9 16.59,9zM5,19c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H6C5.45,18 5,18.45 5,19z"
    )
}

private val _folderShared by lazy {
    roundedIcon(
        "FolderShared",
        "M20,6h-8l-1.41,-1.41C10.21,4.21 9.7,4 9.17,4H4C2.9,4 2.01,4.9 2.01,6L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8C22,6.9 21.1,6 20,6zM15,9c1.1,0 2,0.9 2,2s-0.9,2 -2,2s-2,-0.9 -2,-2S13.9,9 15,9zM19,17h-8v-1c0,-1.33 2.67,-2 4,-2s4,0.67 4,2V17z"
    )
}

private val _liveTv by lazy {
    roundedIcon(
        "LiveTv",
        "M21,6h-7.59l2.94,-2.94c0.2,-0.2 0.2,-0.51 0,-0.71s-0.51,-0.2 -0.71,0L12,5.99L8.36,2.35c-0.2,-0.2 -0.51,-0.2 -0.71,0s-0.2,0.51 0,0.71L10.59,6H3C1.89,6 1,6.89 1,8v12c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V8C23,6.89 22.1,6 21,6zM20,20H4c-0.55,0 -1,-0.45 -1,-1V9c0,-0.55 0.45,-1 1,-1h16c0.55,0 1,0.45 1,1v10C21,19.55 20.55,20 20,20zM9,11.73v4.53c0,0.58 0.63,0.93 1.13,0.64l3.91,-2.27c0.5,-0.29 0.5,-1 0,-1.29l-3.91,-2.27C9.63,10.8 9,11.15 9,11.73z"
    )
}

private val _qrCode2 by lazy {
    roundedIcon(
        "QrCode2",
        "M3,11h8V3H3V11zM5,5h4v4H5V5zM3,21h8v-8H3V21zM5,15h4v4H5V15zM13,3v8h8V3H13zM19,9h-4V5h4V9zM19,19h2v2h-2V19zM13,13h2v2h-2V13zM15,15h2v2h-2V15zM13,17h2v2h-2V17zM15,19h2v2h-2V19zM17,17h2v2h-2V17zM17,13h2v2h-2V13zM19,15h2v2h-2V15z"
    )
}

private val _repeat by lazy {
    roundedIcon(
        "Repeat",
        "M7,7h10v1.79c0,0.45 0.54,0.67 0.85,0.35l2.79,-2.79c0.2,-0.2 0.2,-0.51 0,-0.71l-2.79,-2.79C17.54,2.54 17,2.76 17,3.21V5H6C5.45,5 5,5.45 5,6v4c0,0.55 0.45,1 1,1s1,-0.45 1,-1V7zM17,17H7v-1.79c0,-0.45 -0.54,-0.67 -0.85,-0.35l-2.79,2.79c-0.2,0.2 -0.2,0.51 0,0.71l2.79,2.79C6.46,21.46 7,21.24 7,20.79V19h11c0.55,0 1,-0.45 1,-1v-4c0,-0.55 -0.45,-1 -1,-1s-1,0.45 -1,1V17z"
    )
}

private val _skipPrevious by lazy {
    roundedIcon(
        "SkipPrevious",
        "M7,6c0.55,0 1,0.45 1,1v10c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V7C6,6.45 6.45,6 7,6zM10.66,12.82l5.77,4.07c0.66,0.47 1.58,-0.01 1.58,-0.82V7.93c0,-0.81 -0.91,-1.28 -1.58,-0.82l-5.77,4.07C10.09,11.58 10.09,12.42 10.66,12.82z"
    )
}

private val _translate by lazy {
    roundedIcon(
        "Translate",
        "M12.87,15.07l-2.54,-2.51l0.03,-0.03c1.74,-1.94 2.98,-4.17 3.71,-6.53H16c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1h-5V3c0,-0.55 -0.45,-1 -1,-1S9,2.45 9,3v1H4C3.45,4 3,4.45 3,5s0.45,1 1,1h8.17c-0.67,1.93 -1.73,3.76 -3.17,5.35c-0.91,-1.01 -1.67,-2.13 -2.28,-3.35H5.71c0.73,1.63 1.73,3.17 2.98,4.56l-5.09,5.02c-0.39,0.39 -0.39,1.02 0,1.41s1.02,0.39 1.41,0l4.99,-4.99l2.42,2.42L12.87,15.07zM18.5,10h-2L12,22h2l1.12,-3h4.75L21,22h2L18.5,10zM15.88,17l1.62,-4.33L19.12,17H15.88z"
    )
}

private val _bookmarks by lazy {
    roundedIcon(
        "Bookmarks",
        "M19,18l2,1V3c0,-1.1 -0.9,-2 -2,-2H8.99C7.89,1 7,1.9 7,3h10c1.1,0 2,0.9 2,2V18zM15,5H5C3.9,5 3,5.9 3,7v16l7,-3l7,3V7C17,5.9 16.1,5 15,5z"
    )
}

val Icons.Rounded.AspectRatio: ImageVector get() = _aspectRatio
val Icons.Rounded.AutoAwesome: ImageVector get() = _autoAwesome
val Icons.Rounded.Bedtime: ImageVector get() = _bedtime
val Icons.Rounded.Bookmarks: ImageVector get() = _bookmarks
val Icons.Rounded.Brightness6: ImageVector get() = _brightness6
val Icons.Rounded.ClosedCaptionDisabled: ImageVector get() = _closedCaptionDisabled
val Icons.Rounded.ContentPaste: ImageVector get() = _contentPaste
val Icons.Rounded.DeleteOutline: ImageVector get() = _deleteOutline
val Icons.Rounded.Dns: ImageVector get() = _dns
val Icons.Rounded.Download: ImageVector get() = _download
val Icons.Rounded.ErrorOutline: ImageVector get() = _errorOutline
val Icons.Rounded.FastForward: ImageVector get() = _fastForward
val Icons.Rounded.FastRewind: ImageVector get() = _fastRewind
val Icons.Rounded.FolderOpen: ImageVector get() = _folderOpen
val Icons.Rounded.FolderShared: ImageVector get() = _folderShared
val Icons.Rounded.Forward10: ImageVector get() = _forward10
val Icons.Rounded.GraphicEq: ImageVector get() = _graphicEq
val Icons.Rounded.Headphones: ImageVector get() = _headphones
val Icons.Rounded.HighQuality: ImageVector get() = _highQuality
val Icons.Rounded.Key: ImageVector get() = _key
val Icons.Rounded.Link: ImageVector get() = _link
val Icons.Rounded.LiveTv: ImageVector get() = _liveTv
val Icons.Rounded.LockOpen: ImageVector get() = _lockOpen
val Icons.Rounded.Memory: ImageVector get() = _memory
val Icons.Rounded.Movie: ImageVector get() = _movie
val Icons.Rounded.NetworkCheck: ImageVector get() = _networkCheck
val Icons.Rounded.Pause: ImageVector get() = _pause
val Icons.Rounded.PictureInPictureAlt: ImageVector get() = _pictureInPictureAlt
val Icons.Rounded.PlaylistPlay: ImageVector get() = _playlistPlay
val Icons.Rounded.PowerSettingsNew: ImageVector get() = _powerSettingsNew
val Icons.Rounded.Public: ImageVector get() = _public
val Icons.Rounded.PushPin: ImageVector get() = _pushPin
val Icons.Rounded.QrCode2: ImageVector get() = _qrCode2
val Icons.Rounded.RadioButtonUnchecked: ImageVector get() = _radioButtonUnchecked
val Icons.Rounded.Remove: ImageVector get() = _remove
val Icons.Rounded.Repeat: ImageVector get() = _repeat
val Icons.Rounded.Replay10: ImageVector get() = _replay10
val Icons.Rounded.ScreenRotation: ImageVector get() = _screenRotation
val Icons.Rounded.Shield: ImageVector get() = _shield
val Icons.Rounded.SkipNext: ImageVector get() = _skipNext
val Icons.Rounded.SkipPrevious: ImageVector get() = _skipPrevious
val Icons.Rounded.Speed: ImageVector get() = _speed
val Icons.Rounded.Subtitles: ImageVector get() = _subtitles
val Icons.Rounded.SwapHoriz: ImageVector get() = _swapHoriz
val Icons.Rounded.Sync: ImageVector get() = _sync
val Icons.Rounded.Translate: ImageVector get() = _translate
val Icons.Rounded.Tune: ImageVector get() = _tune
val Icons.Rounded.Tv: ImageVector get() = _tv
val Icons.Rounded.VideoFile: ImageVector get() = _videoFile
val Icons.Rounded.VideoLibrary: ImageVector get() = _videoLibrary
val Icons.Rounded.Visibility: ImageVector get() = _visibility
val Icons.Rounded.VisibilityOff: ImageVector get() = _visibilityOff
val Icons.Rounded.VpnKey: ImageVector get() = _vpnKey
val Icons.Rounded.ZoomIn: ImageVector get() = _zoomIn

private val _openWith by lazy {
    roundedIcon(
        "OpenWith",
        "M10,9h4V6h3l-5,-5l-5,5h3V9zM9,10H6V7l-5,5l5,5v-3h3V10zM23,12l-5,-5v3h-3v4h3v3L23,12zM14,15h-4v3H7l5,5l5,-5h-3V15z"
    )
}

private val _formatAlignCenter by lazy {
    roundedIcon(
        "FormatAlignCenter",
        "M7,16c0,0.55 0.45,1 1,1h8c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H8C7.45,15 7,15.45 7,16zM4,21h16c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1S3.45,21 4,21zM4,13h16c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H4c-0.55,0 -1,0.45 -1,1S3.45,13 4,13zM7,8c0,0.55 0.45,1 1,1h8c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H8C7.45,7 7,7.45 7,8zM3,4c0,0.55 0.45,1 1,1h16c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H4C3.45,3 3,3.45 3,4z"
    )
}

val Icons.Rounded.OpenWith: ImageVector get() = _openWith
val Icons.Rounded.FormatAlignCenter: ImageVector get() = _formatAlignCenter

private val _cloud by lazy {
    roundedIcon(
        "Cloud",
        "M19.35,10.04C18.67,6.59 15.64,4 12,4C9.11,4 6.6,5.64 5.35,8.04C2.34,8.36 0,10.91 0,14c0,3.31 2.69,6 6,6h13c2.76,0 5,-2.24 5,-5C24,12.36 21.95,10.22 19.35,10.04z"
    )
}

private val _storage by lazy {
    roundedIcon(
        "Storage",
        "M4,20h16c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2H4c-1.1,0 -2,0.9 -2,2S2.9,20 4,20zM4,17h2v2H4V17zM2,6c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2H4C2.9,4 2,4.9 2,6zM6,7H4V5h2V7zM4,14h16c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2H4c-1.1,0 -2,0.9 -2,2S2.9,14 4,14zM4,11h2v2H4V11z"
    )
}

val Icons.Rounded.Cloud: ImageVector get() = _cloud
val Icons.Rounded.Storage: ImageVector get() = _storage

