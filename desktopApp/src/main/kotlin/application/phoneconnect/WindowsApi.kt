package application.phoneconnect

import com.sun.jna.FunctionMapper

internal val windowsFunctionMapper = FunctionMapper { _, method -> method.name.replaceFirstChar(Char::uppercaseChar) }
