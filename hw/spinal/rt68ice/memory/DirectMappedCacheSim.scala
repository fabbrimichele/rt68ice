package rt68ice.memory

import spinal.core.sim._

object DirectMappedCacheSim extends App {
  SimConfig.compile(DirectMappedCache()).doSim { dut =>
    dut.clockDomain.forkStimulus(period = 10)
    val main = dut.io.mainBus
    val ram = dut.io.ramBus

    // Word-addressed backing store. A burst packs the lowest address in bits 15:0.
    val ramWords = scala.collection.mutable.Map.empty[Long, Int]
    val lineMask = (BigInt(1) << 64) - 1
    def packedLine(address: Long): BigInt = {
      val base = address & ~7L
      (0 until 4).foldLeft(BigInt(0)) { (packed, word) =>
        val wordAddress = base + word * 2
        val data = ramWords.getOrElse(wordAddress, ((wordAddress >> 1) ^ 0x5A5A).toInt & 0xFFFF)
        packed | (BigInt(data) << (word * 16))
      }
    }

    // Start a CPU read; default to both byte lanes for a full word.
    def startRead(address: Long, upper: Boolean = true, lower: Boolean = true): Unit = {
      main.address #= address
      main.wr #= false
      main.uds #= upper
      main.lds #= lower
      main.sel #= true
      sleep(1)
    }

    // Call after checking readiness and data, to accept and end the CPU read.
    def finishRead(): Unit = {
      dut.clockDomain.waitSampling()
      main.sel #= false
      main.uds #= false
      main.lds #= false
      sleep(1)
    }

    // RAM completion must cross the response register before reaching the CPU.
    def respondFromRam(data: Int): Unit = {
      ramWords(main.address.toLong & ~1L) = data
      val burst = packedLine(main.address.toLong)
      dut.io.ramReadLineData #= burst
      ram.dataIn #= (data ^ 0xFFFF) // The old 16-bit bus must not supply the read.
      ram.ready #= true
      sleep(1)
      assert(!main.ready.toBoolean, "Raw RAM completion must not bypass the response register")
      dut.clockDomain.waitSampling()
      sleep(1)
      assert(main.ready.toBoolean, "Captured RAM completion should release the CPU")
      // Changing the source after capture must not change the CPU response.
      dut.io.ramReadLineData #= (burst ^ lineMask)
      ram.dataIn #= 0xDEAD
      ram.ready #= false
      sleep(1)
      assert(main.ready.toBoolean, "CPU completion must use the captured readiness")
      assert(main.dataIn.toInt == data, "CPU data must use the captured RAM word")
    }

    // Check a full-line downstream read without advancing simulation time.
    def checkRamRead(address: Long): Unit = {
      assert(ram.sel.toBoolean, "RAM request should be selected")
      assert(ram.uds.toBoolean, "RAM upper byte strobe should be asserted")
      assert(ram.lds.toBoolean, "RAM lower byte strobe should be asserted")
      assert(!ram.wr.toBoolean, "RAM request should be a read")
      assert(ram.address.toLong == (address & ~7L),
        f"RAM burst for CPU address $$${address}%X should start at aligned line $$${address & ~7L}%X")
    }

    // A miss registers selection on the edge after the synchronous lookup.
    def launchRamRead(address: Long): Unit = {
      assert(!main.ready.toBoolean, "CPU must stall before registering a miss")
      assert(dut.io.events.readMiss.toBoolean && !dut.io.events.readHit.toBoolean,
        "A miss must emit exactly the miss lookup event")
      assert(!ram.sel.toBoolean, "RAM selection must wait for the request register")
      dut.clockDomain.waitSampling()
      sleep(1)
      checkRamRead(address)
    }

    // Writes below apply the actual downstream address/data/byte lanes to RAM.

    def releaseCpuRequest(): Unit = {
      main.sel #= false
      main.uds #= false
      main.lds #= false
      main.wr #= false
      sleep(1)
      assert(!ram.sel.toBoolean, "RAM should be deselected after releasing the CPU request")
    }

    def startWrite(address: Long, data: Int, upper: Boolean = true, lower: Boolean = true): Unit = {
      val previousAddress = ram.address.toLong
      val previousData = ram.dataOut.toInt
      ram.ready #= false
      main.address #= address
      main.dataOut #= data
      main.wr #= true
      main.uds #= upper
      main.lds #= lower
      main.sel #= true
      sleep(1)
      assert(!main.ready.toBoolean, "CPU must stall before capturing a write")
      assert(dut.io.events.writeRequest.toBoolean, "Write acceptance must emit a write event")
      assert(!ram.sel.toBoolean, "RAM must stay deselected until the write is captured")
      assert(ram.address.toLong == previousAddress, "RAM address must change only on the capture edge")
      assert(ram.dataOut.toInt == previousData, "RAM data must change only on the capture edge")
      dut.clockDomain.waitSampling()
      sleep(1)
    }

    def checkRamWrite(address: Long, data: Int, upper: Boolean, lower: Boolean): Unit = {
      assert(ram.sel.toBoolean, "RAM write should remain selected")
      assert(ram.wr.toBoolean, "RAM direction should be write")
      assert(ram.address.toLong == address, "RAM write address should remain stable")
      assert(ram.dataOut.toInt == data, "RAM write data should remain stable")
      assert(ram.uds.toBoolean == upper, "RAM write should preserve the upper byte strobe")
      assert(ram.lds.toBoolean == lower, "RAM write should preserve the lower byte strobe")
    }

    // The CPU accepts a posted write before SDRAM completes it. End the CPU
    // transaction independently so later requests cannot accidentally replay it.
    def acceptPostedWrite(address: Long, data: Int,
                          upper: Boolean = true, lower: Boolean = true): Unit = {
      assert(!ram.ready.toBoolean, "Exercise early CPU acknowledgement while SDRAM is busy")
      assert(main.ready.toBoolean, "A buffered write must release the CPU without RAM completion")
      assert(!dut.io.events.writeRequest.toBoolean, "The lookup must not count the write again")
      checkRamWrite(address, data, upper, lower)
      dut.clockDomain.waitSampling()
      main.sel #= false
      main.wr #= false
      main.uds #= false
      main.lds #= false
      sleep(1)
      checkRamWrite(address, data, upper, lower)
    }

    // Complete only the downstream transaction. The CPU may be idle, reading
    // the cache, or stalled on another request throughout this operation.
    def finishPendingWrite(address: Long, data: Int,
                           upper: Boolean = true, lower: Boolean = true,
                           waitCycles: Int = 3, holdReady: Boolean = false): Unit = {
      checkRamWrite(address, data, upper, lower)
      for (_ <- 0 until waitCycles) {
        assert(!dut.io.events.writeRequest.toBoolean,
          "An occupied buffer must not accept another CPU write")
        dut.clockDomain.waitSampling()
        sleep(1)
        checkRamWrite(address, data, upper, lower)
      }

      // Use actual downstream signals, independently of the CPU request.
      val wordAddress = ram.address.toLong & ~1L
      val mask = (if (ram.uds.toBoolean) 0xff00 else 0) |
        (if (ram.lds.toBoolean) 0x00ff else 0)
      val oldWord = ramWords.getOrElse(wordAddress, 0)
      val newWord = (oldWord & (~mask & 0xffff)) | (ram.dataOut.toInt & mask)
      // Write responses must never supply a cache fill or a later read response.
      dut.io.ramReadLineData #= BigInt("0123456789ABCDEF", 16)
      ram.ready #= true
      sleep(1)
      checkRamWrite(address, data, upper, lower)
      dut.clockDomain.waitSampling()
      ramWords(wordAddress) = newWord
      sleep(1)
      checkRamWrite(address, data, upper, lower)
      if (!holdReady) ram.ready #= false
      dut.clockDomain.waitSampling()
      sleep(1)
      assert(!ram.sel.toBoolean, "Registered write completion must release RAM before another launch")
    }

    def completeRamWrite(address: Long, data: Int,
                         upper: Boolean = true, lower: Boolean = true, waitCycles: Int = 3): Unit = {
      acceptPostedWrite(address, data, upper, lower)
      finishPendingWrite(address, data, upper, lower, waitCycles)
    }

    // Read the RAM model through the cache and check whether RAM was accessed.
    // The returned value is also checked against explicit constants by callers.
    def readStoredWord(address: Long, expectHit: Boolean): Int = {
      ram.ready #= false
      ram.dataIn #= 0xDEAD
      dut.io.ramReadLineData #= lineMask
      startRead(address)
      assert(!main.ready.toBoolean, "CPU read should stall during lookup")
      assert(!ram.sel.toBoolean, "Lookup should not select RAM before its clock edge")
      dut.clockDomain.waitSampling()
      sleep(1)
      if (expectHit) {
        assert(main.ready.toBoolean, f"Expected a cache hit at CPU address $$${address}%X")
        assert(dut.io.events.readHit.toBoolean && !dut.io.events.readMiss.toBoolean,
          "A hit must emit exactly the hit lookup event")
        assert(!dut.io.events.readStall.toBoolean, "The completed hit must not count as a stall")
        assert(!ram.sel.toBoolean, "Read hit must not access RAM")
      } else {
        assert(!main.ready.toBoolean, f"Expected a cache miss at CPU address $$${address}%X")
        launchRamRead(address)
        dut.clockDomain.waitSampling()
        sleep(1)
        assert(!main.ready.toBoolean, "Read miss must wait for the RAM response")
        checkRamRead(address)
        respondFromRam(ramWords(address & ~1L))
        assert(main.ready.toBoolean, "Read should complete with the RAM response")
      }
      val result = main.dataIn.toInt
      assert(result == ramWords(address & ~1L), "CPU should see the word stored in RAM")
      finishRead()
      assert(!ram.sel.toBoolean, "RAM should be deselected after reading the stored word")
      result
    }

    // RAM validity is swept after each reset. No downstream access may escape
    // during initialization, and an idle CPU is released once the sweep ends.
    def waitForInitialization(): Unit = {
      dut.clockDomain.waitSampling(2)
      sleep(1)
      var cycles = 0
      while (!main.ready.toBoolean && cycles < 1030) {
        assert(!ram.sel.toBoolean && !ram.wr.toBoolean,
          "Invalidation must not access SDRAM")
        assert(!dut.io.events.readHit.toBoolean && !dut.io.events.readMiss.toBoolean &&
          !dut.io.events.writeRequest.toBoolean, "Invalidation must not count as a CPU transaction")
        dut.clockDomain.waitSampling()
        sleep(1)
        cycles += 1
      }
      assert(main.ready.toBoolean && cycles >= 1000 && cycles <= 1024,
        s"Expected a bounded 1024-entry initialization sweep, observed $cycles cycles")
    }

    // Initialize every input with the CPU bus idle.
    main.address #= 0
    main.dataOut #= 0
    main.wr #= false
    main.uds #= false
    main.lds #= false
    main.sel #= false
    ram.dataIn #= 0
    dut.io.ramReadLineData #= 0
    ram.ready #= true
    ram.irq #= false

    waitForInitialization()

    // ------- Read -------
    ram.ready #= false
    startRead(0x1234L)

    assert(!main.ready.toBoolean, "CPU should be stalled")
    assert(!ram.sel.toBoolean, "RAM should not be selected yet")

    dut.clockDomain.waitSampling()
    sleep(1)

    assert(!main.ready.toBoolean, "CPU should be stalled")
    launchRamRead(0x1234L)

    // RAM takes three more cycles to respond. The request must stay active.
    for (_ <- 0 until 3) {
      dut.clockDomain.waitSampling()
      sleep(1)
      assert(!main.ready.toBoolean, "CPU should remain stalled while RAM waits")
      checkRamRead(0x1234L)
    }

    // Present the whole line; completion and data must pass the response register.
    respondFromRam(0xA55A)
    assert(main.ready.toBoolean, "CPU should be ready when RAM completes")
    assert(main.dataIn.toInt == 0xA55A, "CPU should receive the RAM word")

    // Accept the result and cache fill, then release the CPU request.
    finishRead()
    assert(!ram.sel.toBoolean, "RAM should be deselected after completion")


    // ------- Cache-hit -------
    ram.dataIn #= 0xDEAD // Different from the cached word; RAM must not supply this read.
    ram.ready #= false
    startRead(0x1234L)

    assert(!main.ready.toBoolean, "CPU should stall during the hit lookup")
    assert(!ram.sel.toBoolean, "Hit lookup should not select RAM")

    dut.clockDomain.waitSampling()
    sleep(1)
    assert(main.ready.toBoolean, "Cache hit should complete without waiting for RAM")
    assert(main.dataIn.toInt == 0xA55A, "Cache hit should return the stored word")
    assert(!ram.sel.toBoolean, "Cache hit should not select RAM")
    assert(!ram.uds.toBoolean, "Cache hit should not assert the RAM upper byte strobe")
    assert(!ram.lds.toBoolean, "Cache hit should not assert the RAM lower byte strobe")

    // Accept the cached result and release the CPU request.
    finishRead()
    assert(!ram.sel.toBoolean, "RAM should remain deselected after the hit")

    // ------- Every word offset on a miss, then all four words hit -------
    // Distinct words expose reversed burst packing or a constant word selector.
    for (firstWord <- 0 until 4) {
      val base = 0x10000L + firstWord * 8
      for (word <- 0 until 4) {
        ramWords(base + word * 2) = 0x8100 + firstWord * 0x10 + word
      }
      val firstAddress = base + firstWord * 2
      assert(readStoredWord(firstAddress, expectHit = false) == 0x8100 + firstWord * 0x10 + firstWord,
        "A miss at any word offset must return that word from the aligned burst")
      for (word <- 0 until 4) {
        assert(readStoredWord(base + word * 2, expectHit = true) == 0x8100 + firstWord * 0x10 + word,
          "One burst fill must cache all four words in address order")
      }
    }

    // ------- Conflict and replacement -------
    // $1234 and $3234 are $2000 bytes apart: same slot $246, different tags.
    // Replace the entire $1230 line with $3230, then verify $1234 misses again.
    for ((address, data) <- Seq((0x3234L, 0xBEEF), (0x1234L, 0xA55A))) {
      ram.ready #= false
      ram.dataIn #= 0xDEAD
      startRead(address)
      assert(!main.ready.toBoolean, "Conflicting read should stall during lookup")
      assert(!ram.sel.toBoolean, "Conflict lookup should not select RAM yet")

      dut.clockDomain.waitSampling()
      sleep(1)
      assert(!main.ready.toBoolean, "Different tag in the same slot must cause a miss")
      launchRamRead(address)

      // Enter the RAM-wait state before supplying the replacement word.
      dut.clockDomain.waitSampling()
      sleep(1)
      assert(!main.ready.toBoolean, "Conflicting read should wait for RAM")
      checkRamRead(address)
      respondFromRam(data)
      assert(main.ready.toBoolean, "Replacement read should complete with RAM")
      assert(main.dataIn.toInt == data, "Replacement read should return the RAM word")
      finishRead()
      assert(!ram.sel.toBoolean, "RAM should be deselected after replacement")

      // The replacement must now hit, independently of RAM data and readiness.
      ram.ready #= false
      ram.dataIn #= 0xDEAD
      startRead(address)
      assert(!main.ready.toBoolean, "Replacement hit should stall during lookup")
      assert(!ram.sel.toBoolean, "Replacement hit lookup should not select RAM")
      dut.clockDomain.waitSampling()
      sleep(1)
      assert(main.ready.toBoolean, "Replacement word should now hit")
      assert(main.dataIn.toInt == data, "Hit should return the replacement word")
      assert(!ram.sel.toBoolean, "Replacement hit should not access RAM")
      assert(!ram.uds.toBoolean, "Replacement hit should not assert upper RAM strobe")
      assert(!ram.lds.toBoolean, "Replacement hit should not assert lower RAM strobe")
      finishRead()
      assert(!ram.sel.toBoolean, "RAM should remain deselected after replacement hit")
    }

    // ------- Reset invalidation -------

    // Read hits
    ram.ready #= false
    startRead(0x1234L)

    assert(!main.ready.toBoolean, "CPU should stall during the hit lookup")
    assert(!ram.sel.toBoolean, "Hit lookup should not select RAM")

    dut.clockDomain.waitSampling()
    sleep(1)
    assert(main.ready.toBoolean, "Cache hit should complete without waiting for RAM")
    assert(main.dataIn.toInt == 0xA55A, "Cache hit should return the stored word")
    assert(!ram.sel.toBoolean, "Cache hit should not select RAM")
    assert(!ram.uds.toBoolean, "Cache hit should not assert the RAM upper byte strobe")
    assert(!ram.lds.toBoolean, "Cache hit should not assert the RAM lower byte strobe")

    // Accept the cached result and release the CPU request.
    finishRead()
    assert(!ram.sel.toBoolean, "RAM should remain deselected after the hit")

    // Reset
    dut.clockDomain.assertReset()
    dut.clockDomain.waitRisingEdge(2)
    dut.clockDomain.deassertReset()
    waitForInitialization()

    // The previously cached address must miss after reset.
    ram.ready #= false
    ram.dataIn #= 0xDEAD
    startRead(0x1234L)

    assert(!main.ready.toBoolean, "CPU should stall during the post-reset lookup")
    assert(!ram.sel.toBoolean, "Post-reset lookup should not select RAM before the lookup edge")

    dut.clockDomain.waitSampling()
    sleep(1)
    assert(!main.ready.toBoolean, "Reset should invalidate the entry and cause a miss")
    launchRamRead(0x1234L)

    // Enter the RAM-wait state and verify the CPU is still stalled.
    dut.clockDomain.waitSampling()
    sleep(1)
    assert(!main.ready.toBoolean, "Post-reset miss should wait for RAM data")
    checkRamRead(0x1234L)

    // A different word proves this read uses RAM rather than stale cached data.
    respondFromRam(0xCAFE)
    assert(main.ready.toBoolean, "Post-reset read should complete when RAM is ready")
    assert(main.dataIn.toInt == 0xCAFE, "Post-reset read should return the new RAM word")

    // Accept the RAM result and refill, then release the CPU request.
    finishRead()
    assert(!ram.sel.toBoolean, "RAM should be deselected after the post-reset read")

    // ------- Consecutive words without deselection -------
    // Within a line the second word hits after the first miss. Across a line
    // boundary both words miss on the first traversal. CPU selection stays high.
    for ((firstAddress, secondAddress, sameLine) <-
         Seq((0x2000L, 0x2002L, true), (0x2106L, 0x2108L, false));
         cached <- Seq(false, true)) {
      ramWords(firstAddress) = 0x1122
      ramWords(secondAddress) = 0x3344
      for ((address, data) <- Seq((firstAddress, 0x1122), (secondAddress, 0x3344))) {
        ram.ready #= false
        ram.dataIn #= 0xDEAD
        startRead(address)
        assert(!main.ready.toBoolean, "Each word should stall during lookup")
        assert(!ram.sel.toBoolean, "Word lookup should not select RAM before its edge")

        dut.clockDomain.waitSampling()
        sleep(1)
        if (cached || (sameLine && address == secondAddress)) {
          assert(main.ready.toBoolean, "A consecutive word in an already filled line should hit")
          assert(main.dataIn.toInt == data, "Hit should return the correct consecutive word")
          assert(!ram.sel.toBoolean, "Consecutive hit should not select RAM")
          assert(!ram.uds.toBoolean && !ram.lds.toBoolean,
            "Consecutive hit should not assert RAM strobes")
        } else {
          assert(!main.ready.toBoolean, "Uncached consecutive word should miss")
          launchRamRead(address)
          // Exercise a delayed response for each half of the longword.
          for (_ <- 0 until 2) {
            dut.clockDomain.waitSampling()
            sleep(1)
            assert(!main.ready.toBoolean, "CPU should wait for each consecutive RAM read")
            checkRamRead(address)
          }
          respondFromRam(data)
          assert(main.ready.toBoolean, "Consecutive RAM read should complete")
          assert(main.dataIn.toInt == data, "Miss should return the correct consecutive word")
        }

        assert(main.sel.toBoolean && main.uds.toBoolean && main.lds.toBoolean,
          "CPU selection and both strobes should remain asserted for the longword")
        if (address == firstAddress) {
          // Accept the first word, then change only the address for the second.
          // Do not call finishRead(): it would deselect the CPU bus.
          dut.clockDomain.waitSampling()
        } else {
          finishRead()
          assert(!ram.sel.toBoolean, "RAM should be deselected after the second word")
        }
      }
    }

    // ------- Byte reads -------
    // Exercise both an even/upper-byte miss and an odd/lower-byte miss.
    // Each miss must fetch a whole word so the other byte can subsequently hit.
    for ((base, firstLower, data) <- Seq((0x3000L, false, 0xA17C), (0x300AL, true, 0x6BD2))) {
      for (cached <- Seq(false, true)) {
        val lower = if (cached) !firstLower else firstLower
        val address = base + (if (lower) 1 else 0)
        val expectedByte = if (lower) data & 0xff else (data >> 8) & 0xff
        ram.ready #= false
        ram.dataIn #= 0xDEAD
        startRead(address, upper = !lower, lower = lower)
        assert(!main.ready.toBoolean, "Byte read should stall during lookup")
        assert(!ram.sel.toBoolean, "Byte lookup should not select RAM before its edge")

        dut.clockDomain.waitSampling()
        sleep(1)
        if (cached) {
          assert(main.ready.toBoolean, "The other byte of the filled word should hit")
          assert(!ram.sel.toBoolean, "Byte hit should not select RAM")
          assert(!ram.uds.toBoolean && !ram.lds.toBoolean,
            "Byte hit should not assert RAM strobes")
        } else {
          assert(!main.ready.toBoolean, "Uncached byte read should miss")
          // Even an odd-byte request must fetch the aligned four-word line.
          launchRamRead(address)
          dut.clockDomain.waitSampling()
          sleep(1)
          assert(!main.ready.toBoolean, "Byte miss should wait for RAM")
          checkRamRead(address)
          respondFromRam(data)
          assert(main.ready.toBoolean, "Byte miss should complete with the RAM response")
        }

        // TG68K selects the requested byte from its original bus lane.
        val receivedByte = if (lower) main.dataIn.toInt & 0xff else (main.dataIn.toInt >> 8) & 0xff
        assert(receivedByte == expectedByte, "Byte read should return the correct byte lane")
        finishRead()
        assert(!ram.sel.toBoolean, "RAM should be deselected after the byte read")
      }

      // Both bytes, including the one not originally requested, must be cached.
      ram.ready #= false
      ram.dataIn #= 0xDEAD
      startRead(base)
      assert(!main.ready.toBoolean, "Word read after byte fill should stall during lookup")
      assert(!ram.sel.toBoolean, "Word lookup after byte fill should not select RAM")
      dut.clockDomain.waitSampling()
      sleep(1)
      assert(main.ready.toBoolean, "Byte fill should make the complete word hit")
      assert(main.dataIn.toInt == data, "Byte fill should preserve both bytes of the word")
      assert(!ram.sel.toBoolean, "Word hit after byte fill should not access RAM")
      finishRead()
      assert(!ram.sel.toBoolean, "RAM should remain deselected after the word hit")
    }

    // ------- Posted word write-through with delayed SDRAM completion -------
    ramWords(0x4100L) = 0xFFFF
    startWrite(0x4100L, 0x2468)
    completeRamWrite(0x4100L, 0x2468)
    assert(ramWords(0x4100L) == 0x2468, "Word write must reach RAM")
    releaseCpuRequest()

    // ------- Word write hit updates RAM and remains cached -------
    ramWords(0x4300L) = 0x1357
    assert(readStoredWord(0x4300L, expectHit = false) == 0x1357)
    assert(readStoredWord(0x4300L, expectHit = true) == 0x1357)
    startWrite(0x4300L, 0xCAFE)
    completeRamWrite(0x4300L, 0xCAFE)
    releaseCpuRequest()
    assert(ramWords(0x4300L) == 0xCAFE, "Cached-address write must update RAM")
    assert(readStoredWord(0x4300L, expectHit = true) == 0xCAFE,
      "Write hit must update the cached word without invalidation or a refill")

    // ------- Write miss must preserve a different tag in the same slot -------
    // $5200 and $7204 share slot $240, with tags 2 and 3 respectively.
    val preservedLine = 0x5200L
    val writeMissAddress = 0x7204L
    val preservedWords = Seq(0x1357, 0x2468, 0x369C, 0x48AD)
    for ((data, word) <- preservedWords.zipWithIndex) {
      ramWords(preservedLine + word * 2) = data
    }
    assert(readStoredWord(preservedLine, expectHit = false) == preservedWords.head)

    // Leave the last lookup on another slot with tag 3. This also catches a
    // missing synchronous lookup for writes: stale tag 3 would falsely hit.
    ramWords(0x7208L) = 0xBEEF
    assert(readStoredWord(0x7208L, expectHit = false) == 0xBEEF)
    assert(readStoredWord(0x7208L, expectHit = true) == 0xBEEF)

    ramWords(writeMissAddress) = 0xFFFF
    startWrite(writeMissAddress, 0xABCD)
    completeRamWrite(writeMissAddress, 0xABCD)
    releaseCpuRequest()
    assert(ramWords(writeMissAddress) == 0xABCD,
      "A conflicting write miss must still update its original SDRAM address")
    for ((data, word) <- preservedWords.zipWithIndex) {
      assert(readStoredWord(preservedLine + word * 2, expectHit = true) == data,
        "A write miss with a different tag must preserve every word of the cached line")
    }
    assert(readStoredWord(0x7208L, expectHit = true) == 0xBEEF,
      "A write miss must also preserve lines in other slots")
    assert(readStoredWord(writeMissAddress, expectHit = false) == 0xABCD,
      "A conflicting write miss must not allocate a line; a later read must fetch RAM")

    // ------- Write miss must not allocate -------
    ramWords(0x4406L) = 0xFFFF
    startWrite(0x4406L, 0x789A)
    completeRamWrite(0x4406L, 0x789A)
    releaseCpuRequest()
    assert(ramWords(0x4406L) == 0x789A, "Uncached-address write must update RAM")
    assert(readStoredWord(0x4406L, expectHit = false) == 0x789A,
      "Write miss must not create a valid cache entry")
    assert(readStoredWord(0x4406L, expectHit = true) == 0x789A)

    // ------- Byte writes preserve the unselected RAM byte -------
    ramWords(0x4500L) = 0x1122
    ramWords(0x4502L) = 0x3344
    ramWords(0x4504L) = 0xA17C
    ramWords(0x4506L) = 0x7788
    assert(readStoredWord(0x4504L, expectHit = false) == 0xA17C)
    // The unselected data lane deliberately differs from the preserved byte.
    startWrite(0x4504L, 0xB6E9, upper = true, lower = false)
    completeRamWrite(0x4504L, 0xB6E9, upper = true, lower = false)
    releaseCpuRequest()
    assert(ramWords(0x4504L) == 0xB67C, "Upper byte write must preserve the lower byte")
    assert(readStoredWord(0x4500L, expectHit = true) == 0x1122,
      "Upper byte write must preserve neighbouring words as hits")
    assert(readStoredWord(0x4504L, expectHit = true) == 0xB67C,
      "Upper byte write must update the cached word without a refill")
    assert(readStoredWord(0x4504L, expectHit = true) == 0xB67C)

    startWrite(0x4505L, 0x5AD2, upper = false, lower = true)
    completeRamWrite(0x4505L, 0x5AD2, upper = false, lower = true)
    releaseCpuRequest()
    assert(ramWords(0x4504L) == 0xB6D2, "Lower byte write must preserve the upper byte")
    assert(readStoredWord(0x4500L, expectHit = true) == 0x1122,
      "Odd-address byte write must preserve neighbouring words as hits")
    assert(readStoredWord(0x4504L, expectHit = true) == 0xB6D2,
      "Lower byte write must retain the upper byte updated by the previous write")
    assert(readStoredWord(0x4504L, expectHit = true) == 0xB6D2)

    // ------- Consecutive longword halves: second write waits for the buffer -------
    for ((data, word) <- Seq(0xCAFE, 0xDEAD, 0x5566, 0x7788).zipWithIndex)
      ramWords(0x4600L + word * 2) = data
    assert(readStoredWord(0x4600L, expectHit = false) == 0xCAFE)
    startWrite(0x4600L, 0x1122)
    assert(main.ready.toBoolean, "First longword half should be acknowledged early")
    checkRamWrite(0x4600L, 0x1122, true, true)
    dut.clockDomain.waitSampling() // Accept first half, keep sel and strobes high.
    main.address #= 0x4602L
    main.dataOut #= 0x3344
    sleep(1)
    for (_ <- 0 until 5) {
      assert(!main.ready.toBoolean, "Second longword half must wait while the buffer is full")
      assert(!dut.io.events.writeRequest.toBoolean, "A stalled second write must not be counted")
      checkRamWrite(0x4600L, 0x1122, true, true)
      dut.clockDomain.waitSampling()
      sleep(1)
    }
    finishPendingWrite(0x4600L, 0x1122, waitCycles = 0, holdReady = true)
    assert(!main.ready.toBoolean, "Second write still needs its capture and cache lookup")
    assert(dut.io.events.writeRequest.toBoolean, "Freed entry should accept the held second write")
    assert(main.sel.toBoolean && main.uds.toBoolean && main.lds.toBoolean,
      "CPU selection and strobes must remain high between longword halves")
    ram.ready #= false
    dut.clockDomain.waitSampling()
    sleep(1)
    checkRamWrite(0x4602L, 0x3344, true, true)
    completeRamWrite(0x4602L, 0x3344)
    releaseCpuRequest()
    for ((data, word) <- Seq(0x1122, 0x3344, 0x5566, 0x7788).zipWithIndex) {
      assert(ramWords(0x4600L + word * 2) == data, "Both longword halves must reach RAM in order")
      assert(readStoredWord(0x4600L + word * 2, expectHit = true) == data,
        "Consecutive write hits must retain both updated words and their neighbours")
    }

    // ------- Read hits proceed while a posted word/byte write is still pending -------
    for (((upper, lower), lane) <- Seq((true, true), (true, false), (false, true)).zipWithIndex) {
      val base = 0x15000L + lane * 8
      ramWords(base) = 0xA17C
      ramWords(base + 2) = 0x5678
      assert(readStoredWord(base, expectHit = false) == 0xA17C)
      val address = base + (if (!upper) 1 else 0)
      val mask = (if (upper) 0xFF00 else 0) | (if (lower) 0x00FF else 0)
      val expected = (0xA17C & (~mask & 0xFFFF)) | (0xB6E9 & mask)
      startWrite(address, 0xB6E9, upper, lower)
      assert(main.ready.toBoolean, "Write lookup must acknowledge without RAM readiness")
      dut.clockDomain.waitSampling() // Accept write, immediately change direction.
      for ((readAddress, value) <- Seq((base, expected), (base + 2, 0x5678), (base, expected))) {
        startRead(readAddress)
        assert(!main.ready.toBoolean, "Read must perform its own synchronous lookup")
        checkRamWrite(address, 0xB6E9, upper, lower)
        dut.clockDomain.waitSampling()
        sleep(1)
        assert(main.ready.toBoolean && main.dataIn.toInt == value,
          "Read hit must return the latest cached bytes before SDRAM completion")
        assert(dut.io.events.readHit.toBoolean && !dut.io.events.readMiss.toBoolean)
        checkRamWrite(address, 0xB6E9, upper, lower)
        assert(ramWords(base) == 0xA17C, "SDRAM must still contain the old value during these hits")
        finishRead()
        checkRamWrite(address, 0xB6E9, upper, lower)
      }
      finishPendingWrite(address, 0xB6E9, upper, lower)
      releaseCpuRequest()
      assert(ramWords(base) == expected)
      assert(readStoredWord(base, expectHit = true) == expected)
    }

    // ------- Read misses drain the write, including a same-address byte write -------
    // Keep ready high across write completion and read launch, then drop it
    // before the read response edge. The old write response must not satisfy it.
    for (sameAddress <- Seq(true, false); (upper, lower) <- Seq((true, true), (true, false), (false, true))) {
      val base = 0x26000L
      val readAddress = if (sameAddress) base else base + 0x2000L
      // Evict both target tags from this slot before each no-allocate write.
      ramWords(base + 0x4000L) = 0xFEDC
      readStoredWord(base + 0x4000L, expectHit = false)
      ramWords(base) = 0xA17C
      ramWords(base + 0x2000L) = 0x3579
      val address = base + (if (!upper) 1 else 0)
      startWrite(address, 0xB6E9, upper, lower)
      acceptPostedWrite(address, 0xB6E9, upper, lower)
      startRead(readAddress)
      dut.clockDomain.waitSampling()
      sleep(1)
      for (_ <- 0 until 4) {
        assert(!main.ready.toBoolean, "Read miss must stall behind a pending write")
        assert(!dut.io.events.readMiss.toBoolean && !dut.io.events.readHit.toBoolean,
          "Waiting for the write must not repeatedly count or launch a read miss")
        checkRamWrite(address, 0xB6E9, upper, lower)
        dut.clockDomain.waitSampling()
        sleep(1)
      }
      finishPendingWrite(address, 0xB6E9, upper, lower, waitCycles = 0, holdReady = true)
      assert(!main.ready.toBoolean, "Write completion must not acknowledge the waiting read")
      launchRamRead(readAddress) // Also checks the full deselected cycle and miss event.
      assert(!main.ready.toBoolean, "Stale write readiness must not complete the new read")
      ram.ready #= false
      dut.clockDomain.waitSampling(2)
      sleep(1)
      assert(!main.ready.toBoolean, "Read must wait for its own RAM response")
      checkRamRead(readAddress)
      val mask = (if (upper) 0xFF00 else 0) | (if (lower) 0x00FF else 0)
      val written = (0xA17C & (~mask & 0xFFFF)) | (0xB6E9 & mask)
      assert(ramWords(base) == written, "Pending write must reach RAM before the read starts")
      val expected = if (sameAddress) written else 0x3579
      respondFromRam(expected)
      finishRead()
      assert(readStoredWord(readAddress, expectHit = true) == expected,
        "Refill must contain the read response, never the poisoned write response")
    }

    // ------- RAM may complete on the same edge as the CPU write acknowledgement -------
    ramWords(0x17000L) = 0x1234
    assert(readStoredWord(0x17000L, expectHit = false) == 0x1234)
    startWrite(0x17000L, 0xABCD)
    assert(main.ready.toBoolean, "CPU readiness must not depend on RAM readiness")
    ram.ready #= true
    dut.io.ramReadLineData #= lineMask
    dut.clockDomain.waitSampling()
    ramWords(0x17000L) = 0xABCD
    main.sel #= false
    main.wr #= false
    main.uds #= false
    main.lds #= false
    sleep(1)
    checkRamWrite(0x17000L, 0xABCD, true, true)
    dut.clockDomain.waitSampling()
    sleep(1)
    assert(!ram.sel.toBoolean, "Immediate write completion must free the entry")
    ram.ready #= false
    assert(readStoredWord(0x17000L, expectHit = true) == 0xABCD)
    println("Posted-write checks passed: early acknowledgement, overlapping hits, second-write backpressure, ordered misses")

    // ------- Read miss followed by same-address write without CPU deselection -------
    // RAM is already ready: the miss must still wait for registered selection.
    ram.ready #= true
    ramWords(0x4800L) = 0x1357
    dut.io.ramReadLineData #= packedLine(0x4800L)
    ram.dataIn #= 0xDEAD
    startRead(0x4800L)
    dut.clockDomain.waitSampling()
    sleep(1)
    launchRamRead(0x4800L)
    assert(!main.ready.toBoolean, "Even an immediate response must wait for the response register")
    dut.clockDomain.waitSampling()
    sleep(1)
    assert(main.ready.toBoolean, "Immediate RAM response should complete after capture")
    assert(main.dataIn.toInt == 0x1357, "Immediate response must return the RAM word")
    dut.clockDomain.waitSampling()
    sleep(1)
    assert(main.sel.toBoolean, "CPU must remain selected between read and write")
    assert(!ram.sel.toBoolean, "Completed read must release RAM before a same-address write")
    ramWords(0x4800L) = 0x1357
    startWrite(0x4800L, 0xABCD)
    completeRamWrite(0x4800L, 0xABCD)
    releaseCpuRequest()
    assert(readStoredWord(0x4800L, expectHit = true) == 0xABCD,
      "Same-address write must update the word just filled by the preceding read")

    // ------- Every write lane / word offset, with immediate and delayed RAM -------
    val writeLanes = Seq((true, true), (true, false), (false, true))
    var hitCases = 0
    for (waitCycles <- Seq(0, 1, 3, 8); wordOffset <- 0 until 4;
         (upper, lower) <- writeLanes) {
      val base = 0x18000L + hitCases * 8
      val original = Vector(0x1357, 0x2468, 0x369C, 0x48AD)
      for ((value, word) <- original.zipWithIndex) ramWords(base + word * 2) = value
      val writeData = 0xB6E9 ^ (hitCases << 4)
      val mask = (if (upper) 0xFF00 else 0) | (if (lower) 0x00FF else 0)
      val changed = (original(wordOffset) & (~mask & 0xFFFF)) | (writeData & mask)
      val expected = original.updated(wordOffset, changed)
      val address = base + wordOffset * 2 + (if (!upper) 1 else 0)
      readStoredWord(base + ((wordOffset + 1) % 4) * 2, expectHit = false)

      // Leave the previous lookup on a different slot and tag. The write must
      // perform its own synchronous lookup, rather than reuse that old line.
      val other = 0x40000L + 0x800 + hitCases * 8
      ramWords(other) = 0xDA00 + hitCases
      readStoredWord(other, expectHit = false)
      startWrite(address, writeData, upper, lower)

      // The accepted request is already registered. Deliberately change live
      // CPU inputs before acknowledgement to detect accidental use of dataOut/UDS/LDS,
      // address or word offset instead of the captured request.
      main.address #= other + 6
      main.dataOut #= (writeData ^ 0xFFFF)
      main.uds #= !upper
      main.lds #= upper
      completeRamWrite(address, writeData, upper, lower, waitCycles)
      releaseCpuRequest()
      for ((value, word) <- expected.zipWithIndex) {
        assert(ramWords(base + word * 2) == value,
          "Write-through must change only the selected SDRAM bytes")
        assert(readStoredWord(base + word * 2, expectHit = true) == value,
          s"Write-hit case $hitCases must retain all four correct cached words")
      }
      assert(readStoredWord(other, expectHit = true) == 0xDA00 + hitCases,
        "Write hit must not change another cache slot")
      hitCases += 1
    }

    // ------- Every write-miss lane / offset must preserve a conflicting line -------
    var missCases = 0
    for (waitCycles <- Seq(0, 5); wordOffset <- 0 until 4;
         (upper, lower) <- writeLanes) {
      val base = 0x1C000L + missCases * 8
      val conflicting = base + 0x2000
      val resident = Vector(0x1468, 0x2579, 0x368A, 0x479B)
      val backing = Vector(0xA15C, 0xB26D, 0xC37E, 0xD48F)
      for (word <- 0 until 4) {
        ramWords(base + word * 2) = resident(word)
        ramWords(conflicting + word * 2) = backing(word)
      }
      readStoredWord(base, expectHit = false)
      val address = conflicting + wordOffset * 2 + (if (!upper) 1 else 0)
      val value = 0xE6A9
      val mask = (if (upper) 0xFF00 else 0) | (if (lower) 0x00FF else 0)
      val expected = backing.updated(wordOffset,
        (backing(wordOffset) & (~mask & 0xFFFF)) | (value & mask))
      startWrite(address, value, upper, lower)
      completeRamWrite(address, value, upper, lower, waitCycles)
      releaseCpuRequest()
      for (word <- 0 until 4) {
        assert(readStoredWord(base + word * 2, expectHit = true) == resident(word),
          "Write miss must neither overwrite nor invalidate a conflicting cached line")
        assert(ramWords(conflicting + word * 2) == expected(word),
          "Write miss must still update exactly the selected SDRAM bytes")
      }
      assert(readStoredWord(conflicting + wordOffset * 2, expectHit = false) == expected(wordOffset),
        "Write miss must not allocate: the first read still requires a RAM fill")
      for (word <- 0 until 4)
        assert(readStoredWord(conflicting + word * 2, expectHit = true) == expected(word),
          "Fill after write miss must contain the updated RAM data")
      missCases += 1
    }
    println(s"Write-hit update checks passed: $hitCases hit cases and $missCases conflicting-miss cases")

    // ------- Reset must invalidate every slot, including both endpoints -------
    // Fill all slots with one tag before reset; backing RAM changes independently.
    for (slot <- 0 until 1024) {
      val address = 0x100000L + slot * 8
      ramWords(address) = 0x8000 | slot
      readStoredWord(address, expectHit = false)
      readStoredWord(address, expectHit = true)
      ramWords(address) = 0x4000 | slot
    }
    dut.clockDomain.assertReset()
    dut.clockDomain.waitRisingEdge(2)
    dut.clockDomain.deassertReset()
    waitForInitialization()
    // The swept entries contain zero tags/data. Tag zero must still miss:
    // clearing data/tag alone is not a substitute for clearing the valid bit.
    ramWords(0L) = 0xACE1
    assert(readStoredWord(0L, expectHit = false) == 0xACE1)
    for (slot <- 0 until 1024) {
      val address = 0x100000L + slot * 8
      assert(readStoredWord(address, expectHit = false) == (0x4000 | slot),
        s"Reset must invalidate slot $slot even when the tag is unchanged")
      readStoredWord(address, expectHit = true)
    }

    // ------- A CPU read held through reset initialization must not be lost -------
    // Interrupt a sweep halfway through, then verify it restarts in full.
    dut.clockDomain.assertReset()
    dut.clockDomain.waitRisingEdge(2)
    dut.clockDomain.deassertReset()
    dut.clockDomain.waitSampling(400)
    sleep(1)
    assert(!main.ready.toBoolean && !ram.sel.toBoolean)
    dut.clockDomain.assertReset()
    dut.clockDomain.waitRisingEdge(2)
    dut.clockDomain.deassertReset()
    ram.ready #= false
    val queuedAddress = 0x101ff8L
    startRead(queuedAddress)
    var queuedCycles = 0
    while (!ram.sel.toBoolean && queuedCycles < 1032) {
      assert(!main.ready.toBoolean, "A queued read must not finish before initialization and lookup")
      assert(!dut.io.events.readHit.toBoolean, "Stale RAM validity must not produce a hit")
      dut.clockDomain.waitSampling()
      sleep(1)
      queuedCycles += 1
    }
    assert(queuedCycles >= 1024 && queuedCycles < 1032,
      s"Reset during a sweep must restart invalidation; observed $queuedCycles cycles")
    checkRamRead(queuedAddress)
    dut.clockDomain.waitSampling()
    sleep(1)
    respondFromRam(0xBEEF)
    finishRead()
    assert(readStoredWord(queuedAddress, expectHit = true) == 0xBEEF)
    println("RAM validity checks passed: all 1024 slots, reset sweep restart, queued request, unchanged hit/miss pipeline")

  }
}
