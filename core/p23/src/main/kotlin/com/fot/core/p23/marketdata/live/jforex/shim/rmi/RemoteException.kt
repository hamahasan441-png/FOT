package com.fot.core.p23.marketdata.live.jforex.shim.rmi

import java.io.IOException

/** Stand-in for `java.rmi.RemoteException`, which Android lacks (see SdkRewriter). The transport of the SDK throws it for a call that the server did not answer. */
open class RemoteException : IOException {
    constructor() : super()
    constructor(message: String?) : super(message)
    constructor(message: String?, cause: Throwable?) : super(message, cause)
}
