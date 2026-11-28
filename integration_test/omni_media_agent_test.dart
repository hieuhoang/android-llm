import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:llm_text_app/text_generator.dart';

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('Omni agent sees an image and executes a tool', (tester) async {
    const channel = MethodChannel('llm_text_app/build_info');
    await channel.invokeMethod<void>('keepScreenOn', true);
    addTearDown(() => channel.invokeMethod<void>('keepScreenOn', false));
    final directory = await Directory.systemTemp.createTemp('omni-agent-test-');
    addTearDown(() => directory.delete(recursive: true));
    final recorder = ui.PictureRecorder();
    final canvas = ui.Canvas(recorder);
    canvas.drawRect(
      const ui.Rect.fromLTWH(0, 0, 128, 128),
      ui.Paint()..color = const ui.Color(0xffff0000),
    );
    final image = await recorder.endRecording().toImage(128, 128);
    final png = await image.toByteData(format: ui.ImageByteFormat.png);
    image.dispose();
    if (png == null) throw StateError('Failed to encode test image.');
    final file = File('${directory.path}/red.png');
    await file.writeAsBytes(png.buffer.asUint8List());

    final generator = LocalTextGenerator();
    addTearDown(generator.dispose);
    await generator.load(
      (_) {},
      model: ModelChoice.omniQ2,
      stagedMultimodal: true,
    );
    String? calculation;
    final output = await generator
        .generate(
          'What is the main color of the image? Also use the calculate tool to multiply 7 by 8.',
          model: ModelChoice.omniQ2,
          useAgent: true,
          attachments: [
            PromptAttachment(
              kind: AttachmentKind.image,
              path: file.path,
              name: 'red.png',
            ),
          ],
          onCalculation: (value) => calculation = value.description,
        )
        .map((chunk) => chunk.text)
        .join();
    expect(calculation, '7 * 8 = 56.0');
    expect(output.toLowerCase(), contains('red'));
  }, timeout: const Timeout(Duration(minutes: 15)));
}
