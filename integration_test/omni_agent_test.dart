import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/services.dart';
import 'package:integration_test/integration_test.dart';
import 'package:llm_text_app/text_generator.dart';

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('Omni agent runs calculator with Gmail available', (
    tester,
  ) async {
    const channel = MethodChannel('llm_text_app/build_info');
    await channel.invokeMethod<void>('keepScreenOn', true);
    addTearDown(() => channel.invokeMethod<void>('keepScreenOn', false));
    final generator = LocalTextGenerator();
    addTearDown(generator.dispose);
    await generator.load(
      (_) {},
      model: ModelChoice.omniQ2,
      loadProjector: false,
    );
    String? calculation;
    final output = await generator
        .generate(
          'Use the calculate tool to multiply 123 by 456.',
          model: ModelChoice.omniQ2,
          loadProjector: false,
          useAgent: true,
          onCalculation: (value) => calculation = value.description,
          onEmailRequest: (_) async =>
              throw StateError('Unexpected email request'),
        )
        .map((chunk) => chunk.text)
        .join();
    expect(calculation, '123 * 456 = 56088.0');
    expect(output.trim(), isNotEmpty);
  }, timeout: const Timeout(Duration(minutes: 8)));
}
